package com.zhikeban.bishe.rag;

import com.zhikeban.bishe.llm.DegradeException;
import com.zhikeban.bishe.llm.FallbackLlmChain;
import com.zhikeban.bishe.llm.PromptPayload;
import com.zhikeban.bishe.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * **RAG 主链路编排**——按六阶段串起各组件：
 *
 * <pre>
 *   ① 提问受理 → ② 混合检索 → ③ 权限过滤 → ④ 提示词组装 → ⑤ 流式生成 → ⑥ 引用回填
 * </pre>
 *
 * <p>★ 编排层**只做编排**：每个阶段的判定逻辑都在各自组件里（检索在 {@link HybridRetriever}、
 * 越权防线在 {@link PermissionFilter}、预算与截断在 {@link PromptAssembler}、降级链在
 * {@link FallbackLlmChain}、越界引用剔除在 {@link CitationResolver}）。⇒ 换实现不动编排。
 *
 * <p>★★ **无状态**：本类是单例 Bean，且**不持有任何跨请求状态**。每次 {@link #run} 都新建
 * 自己的 {@code traces} 列表并随 {@link RagResult} 返回。早期版本把 trace 存在实例字段里并给
 * {@code run} 加 {@code synchronized} —— 那会让全站问答串行（单次生成 5 秒 ⇒ 约 0.2 QPS），
 * 且并发时留痕互相覆盖。现在**不加锁、不共享**，并发请求互不影响。
 *
 * <p>★ 降级**不算失败**：`⑤` 走全文兜底时阶段仍记"完成"，只把 {@code degraded} 与原因带进回答。
 */
@Service
public class RagOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(RagOrchestrator.class);

    /** 生成阶段上限（给足本地模型冷启动时间，超时由降级链兜底）。 */
    private static final int GENERATE_TIMEOUT_SECONDS = 180;

    /** 融合后保留片数。 */
    private static final int FUSION_TOP_K = 5;

    private final HybridRetriever hybridRetriever;
    private final PermissionFilter permissionFilter;
    private final PromptAssembler promptAssembler;
    private final FallbackLlmChain llmChain;
    private final CitationResolver citationResolver;

    public RagOrchestrator(HybridRetriever hybridRetriever, PermissionFilter permissionFilter,
                           PromptAssembler promptAssembler, FallbackLlmChain llmChain,
                           CitationResolver citationResolver) {
        this.hybridRetriever = hybridRetriever;
        this.permissionFilter = permissionFilter;
        this.promptAssembler = promptAssembler;
        this.llmChain = llmChain;
        this.citationResolver = citationResolver;
    }

    /**
     * 跑一次完整的 RAG 链路。**线程安全**：所有中间状态都是方法局部变量。
     *
     * @param request 请求（课程 / 用户 / 问题）
     * @return 回答 + 本次调用的逐阶段留痕
     */
    public RagResult run(RagRequest request) {
        List<RagTrace> traces = new ArrayList<>(6);

        long t0 = System.currentTimeMillis();
        if (request == null || request.question() == null || request.question().isBlank()) {
            record(traces, "① 提问受理", RagStage.VALIDATE, false, "问题为空 ⇒ 拒绝（不进入检索）", t0);
            throw ApiException.badRequest("提问不能为空");
        }
        record(traces, "① 提问受理", RagStage.VALIDATE, true,
                "courseId=" + request.courseId() + " ｜ userId=" + request.userId(), t0);

        t0 = System.currentTimeMillis();
        List<RetrievedChunk> candidates = hybridRetriever.retrieve(request.question(), request.courseId(), FUSION_TOP_K);
        record(traces, "② 混合检索", RagStage.RETRIEVE, true,
                "召回 " + candidates.size() + " 片（向量一路 ＋ 全文一路 → RRF 融合）", t0);

        t0 = System.currentTimeMillis();
        List<RetrievedChunk> allowed = permissionFilter.apply(candidates, request.userId(), request.courseId());
        record(traces, "③ 权限过滤", RagStage.FILTER, true,
                "保留 " + allowed.size() + " / " + candidates.size() + " 片（越权项一律丢弃，宁空不漏）", t0);

        t0 = System.currentTimeMillis();
        PromptPayload payload = promptAssembler.assemble(allowed, request.history(), request.question());
        record(traces, "④ 提示词组装", RagStage.PROMPT, true,
                "编号片段 " + payload.evidences().size() + " 片 ＋ 系统提示 ＋ 最近 " + payload.history().size() + " 轮", t0);

        t0 = System.currentTimeMillis();
        Generation generation = generate(payload);
        record(traces, "⑤ 流式生成", RagStage.GENERATE, true, generation.detail(), t0);

        t0 = System.currentTimeMillis();
        RagAnswer answer = citationResolver.resolve(generation.pieces(), allowed, request.chatId(),
                generation.degraded(), generation.reason());
        record(traces, "⑥ 引用回填", RagStage.CITE, !answer.citations().isEmpty(),
                "引用卡片 " + answer.citations().size() + " 条（越界编号已剔除）", t0);

        log.info("RAG 链路完成：course={} 证据 {} 片 引用 {} 条 degraded={} 耗时 {}ms",
                request.courseId(), allowed.size(), answer.citations().size(), answer.degraded(),
                traces.stream().mapToLong(RagTrace::ms).sum());
        return new RagResult(answer, traces);
    }

    /**
     * ⑤ 流式生成：本地优先 → API 备选 → **全文检索兜底**。
     * ★ 供方不可用**不抛给上层**：这里接住 {@code DegradeException}，改走第三级并把降级如实带进回答。
     */
    private Generation generate(PromptPayload payload) {
        AtomicReference<DegradeException> resumed = new AtomicReference<>();
        try {
            Flux<String> flux = llmChain.stream(payload)
                    .onErrorResume(DegradeException.class, err -> {
                        resumed.set(err);
                        log.warn("生成阶段降级（{}），改用全文检索兜底", err.getMessage());
                        return llmChain.fullTextFallback(payload);
                    });
            List<String> pieces = flux.collectList().block(Duration.ofSeconds(GENERATE_TIMEOUT_SECONDS));
            DegradeException degradedBy = resumed.get();
            return new Generation(pieces == null ? List.of() : pieces,
                    degradedBy != null,
                    degradedBy == null ? null : degradedBy.getMessage());
        } catch (DegradeException e) {
            log.warn("生成阶段降级（{}），改用全文检索兜底", e.getMessage());
            List<String> pieces = llmChain.fullTextFallback(payload).collectList().block(Duration.ofSeconds(30));
            return new Generation(pieces == null ? List.of() : pieces, true, e.getMessage());
        }
    }

    private void record(List<RagTrace> traces, String label, RagStage stage, boolean ok, String detail, long startMs) {
        traces.add(new RagTrace(label, stage.name(), ok, detail, System.currentTimeMillis() - startMs));
    }

    /** 生成阶段的结果（分片 / 是否降级 / 降级原因）。 */
    private record Generation(List<String> pieces, boolean degraded, String reason) {

        String detail() {
            if (degraded) {
                return "降级为全文检索兜底：" + reason;
            }
            return "本地优先（Ollama）真跑，收到 " + pieces.size() + " 个流式分片";
        }
    }
}

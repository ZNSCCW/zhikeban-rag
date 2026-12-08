package com.zhikeban.bishe.rag;

import com.zhikeban.bishe.llm.DegradeException;
import com.zhikeban.bishe.llm.FallbackLlmChain;
import com.zhikeban.bishe.llm.PromptPayload;
import com.zhikeban.bishe.web.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * `RagOrchestrator` 单测——六阶段编排（① 受理 → ② 检索 → ③ 权限 → ④ 提示词 → ⑤ 生成 → ⑥ 引用），
 * 并验证**留痕随返回值走**（不是实例字段）⇒ 并发调用互不干扰。
 */
class RagOrchestratorTest {

    private HybridRetriever retriever;
    private PermissionFilter permissionFilter;
    private PromptAssembler promptAssembler;
    private FallbackLlmChain llmChain;
    private CitationResolver citationResolver;
    private RagOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        retriever = mock(HybridRetriever.class);
        permissionFilter = mock(PermissionFilter.class);
        promptAssembler = mock(PromptAssembler.class);
        llmChain = mock(FallbackLlmChain.class);
        citationResolver = mock(CitationResolver.class);
        orchestrator = new RagOrchestrator(retriever, permissionFilter, promptAssembler, llmChain, citationResolver);

        when(retriever.retrieve(anyString(), any(), anyInt())).thenReturn(List.of(
                new RetrievedChunk(1L, 10L, "资料A", "第1章", 1, 1.0d, "甲"),
                new RetrievedChunk(2L, 11L, "资料B", "第2章", 2, 0.5d, "乙")));
        when(permissionFilter.apply(anyList(), any(), any())).thenReturn(List.of(
                new RetrievedChunk(1L, 10L, "资料A", "第1章", 1, 1.0d, "甲")));
        when(promptAssembler.assemble(anyList(), anyList(), anyString())).thenReturn(
                new PromptPayload("系统提示", "问题？", List.of("资料A（第1章 · 第 1 页）：甲"), List.of(), 0.2d, 512));
    }

    private RagAnswer answer(boolean degraded, String reason, int citations) {
        List<Citation> cs = citations == 0 ? List.of()
                : List.of(new Citation(10L, "资料A", "第1章", 1, "甲", true));
        return new RagAnswer(1L, "答案正文", cs, degraded, reason, false);
    }

    /** 让 {@code CitationResolver} 把**生成阶段真实的** degraded/reason 透传进 {@code RagAnswer}。 */
    private void stubResolve() {
        when(citationResolver.resolve(anyList(), anyList(), nullable(Long.class), anyBoolean(), nullable(String.class)))
                .thenAnswer(invocation -> answer(invocation.getArgument(3), invocation.getArgument(4), 1));
    }

    @Test
    void happyPathRunsAllSixStagesAndReturnsTraces() {
        when(llmChain.stream(any())).thenReturn(Flux.just("答案", "正文"));
        stubResolve();

        RagResult result = orchestrator.run(new RagRequest(2L, null, 7L, "余弦相似度？", true));
        RagAnswer answer = result.answer();

        assertThat(answer.content()).isEqualTo("答案正文");
        assertThat(answer.citations()).hasSize(1);
        assertThat(answer.degraded()).isFalse();
        assertThat(answer.degradeReason()).isNull();

        assertThat(result.traces()).extracting(RagTrace::stage)
                .containsExactly("VALIDATE", "RETRIEVE", "FILTER", "PROMPT", "GENERATE", "CITE");
        assertThat(result.traces()).allSatisfy(t -> assertThat(t.ok()).isTrue());
        assertThat(result.traces()).extracting(RagTrace::label)
                .containsExactly("① 提问受理", "② 混合检索", "③ 权限过滤", "④ 提示词组装", "⑤ 流式生成", "⑥ 引用回填");
        assertThat(result.traces().get(4).detail()).isEqualTo("本地优先（Ollama）真跑，收到 2 个流式分片");
        assertThat(result.traces().get(5).detail()).contains("引用卡片 1 条");
        assertThat(result.traces()).allSatisfy(t -> assertThat(t.ms()).isGreaterThanOrEqualTo(0L));
    }

    @Test
    void blankQuestionIsRejectedBeforeAnyRetrieval() {
        assertThatThrownBy(() -> orchestrator.run(new RagRequest(2L, null, 7L, "   ", true)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));

        verify(retriever, never()).retrieve(anyString(), any(), anyInt());
    }

    @Test
    void nullRequestIsAlsoRejectedAsBadRequest() {
        assertThatThrownBy(() -> orchestrator.run(null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void synchronousDegradeExceptionSwitchesToFullTextFallbackAndReportsDegraded() {
        when(llmChain.stream(any())).thenThrow(new DegradeException("GENERATE", "本地模型与 API 备选均不可用"));
        when(llmChain.fullTextFallback(any())).thenReturn(Flux.just("兜底正文 [1]"));
        when(citationResolver.resolve(anyList(), anyList(), nullable(Long.class), anyBoolean(), nullable(String.class)))
                .thenReturn(answer(true, "本地模型与 API 备选均不可用", 1));

        RagResult result = orchestrator.run(new RagRequest(2L, null, 7L, "问题？", true));

        assertThat(result.answer().degraded()).isTrue();
        assertThat(result.answer().degradeReason()).isEqualTo("本地模型与 API 备选均不可用");
        assertThat(result.traces().get(4).detail())
                .isEqualTo("降级为全文检索兜底：本地模型与 API 备选均不可用");
        verify(llmChain).fullTextFallback(any());
    }

    @Test
    void degradeExceptionEmittedInsideTheStreamAlsoFallsBack() {
        when(llmChain.stream(any())).thenReturn(Flux.error(new DegradeException("GENERATE", "本地模型生成中断")));
        when(llmChain.fullTextFallback(any())).thenReturn(Flux.just("兜底正文 [1]"));
        stubResolve();

        orchestrator.run(new RagRequest(2L, null, 7L, "问题？", true));

        ArgumentCaptor<Boolean> degraded = ArgumentCaptor.forClass(Boolean.class);
        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        verify(citationResolver).resolve(anyList(), anyList(), nullable(Long.class), degraded.capture(),
                reason.capture());
        verify(llmChain).fullTextFallback(any());

        assertThat(degraded.getValue()).isTrue();
        assertThat(reason.getValue()).isEqualTo("本地模型生成中断");
    }

    @Test
    void eachRunReturnsItsOwnTraceList() {
        when(llmChain.stream(any())).thenReturn(Flux.just("x"));
        stubResolve();

        List<RagTrace> first = orchestrator.run(new RagRequest(2L, null, 7L, "问题？", true)).traces();
        List<RagTrace> second = orchestrator.run(new RagRequest(2L, null, 7L, "问题？", true)).traces();

        assertThat(first).hasSize(6);
        assertThat(second).hasSize(6);
        assertThat(first).isNotSameAs(second);
    }

    /**
     * ★★ 回归：早先 {@code run()} 是 {@code synchronized} + 实例字段 {@code traces}，
     * 并发时留痕互相覆盖、且全站问答串行。现在每次调用各自持有 trace 列表，必须互不干扰。
     */
    @Test
    void concurrentRunsDoNotShareTraceState() throws Exception {
        when(llmChain.stream(any())).thenReturn(Flux.just("答", "案"));
        stubResolve();

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<RagResult>> jobs = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                jobs.add(() -> orchestrator.run(new RagRequest(2L, null, 7L, "并发问题？", true)));
            }
            List<Future<RagResult>> futures = pool.invokeAll(jobs);
            for (Future<RagResult> f : futures) {
                RagResult r = f.get();
                assertThat(r.traces()).hasSize(6);
                assertThat(r.answer().content()).isEqualTo("答案正文");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void forwardsConversationHistoryToPromptAssembler() {
        List<String> history = List.of("用户：什么是向量？\n助手：带方向的量。");
        when(promptAssembler.assemble(anyList(), anyList(), anyString())).thenReturn(
                new PromptPayload("系统提示", "那点积呢？", List.of("资料A：甲"), history, 0.2d, 512));
        when(llmChain.stream(any())).thenReturn(Flux.just("点积答案"));
        stubResolve();

        RagResult result = orchestrator.run(new RagRequest(2L, 12L, 7L, "那点积呢？", true, history));

        verify(promptAssembler).assemble(anyList(), org.mockito.ArgumentMatchers.eq(history),
                org.mockito.ArgumentMatchers.eq("那点积呢？"));
        assertThat(result.traces().get(3).detail()).contains("最近 1 轮");
    }
}

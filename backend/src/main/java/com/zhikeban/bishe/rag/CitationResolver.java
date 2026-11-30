package com.zhikeban.bishe.rag;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * **引用回填**—— "引用溯源"的落地机制。
 *
 * <p>★ 机制：① 从正文里抽取形如 {@code [1]} {@code [2]} 的编号；② **只保留编号落在本次检索集合内**的引用
 * （越界编号 = 模型编造 ⇒ **剔除**）；③ 回填 {@link Citation}（`material_id` / `material_name` /
 * `chapter` / `page_no` / `snippet`）。
 *
 * <p>★ **引用不是模型自由生成**：{@code Citation} 的字段全部来自**检索层**的结构化元数据，
 * 模型只负责"指向哪个编号"。⇒ 即使模型写了越界编号，也不可能凭空造出一条参考文献。
 *
 * <p>★★ 若模型一个编号都没给出（正文没有任何 {@code [n]}），则回填命中片段的前 3 条，
 * 并把它们标成 {@code modelCited = false}。⇒ 前端可以如实区分
 * "模型引用了这片资料" 与 "这只是检索到的候选依据"。**不得**把回填项伪装成模型引用。
 */
@Service
public class CitationResolver {

    /** 引用编号形态：`[1]` ~ `[999]`。 */
    private static final Pattern CITATION = Pattern.compile("\\[(\\d{1,3})]");

    /** 服务端回填时的最多条数（模型未给编号时用）。 */
    private static final int BACKFILL_LIMIT = 3;

    /**
     * 未降级路径的便捷重载。
     *
     * @param deltas 流式分片（拼接为正文）
     * @param hits   本次检索集合（**编号的唯一合法来源**）
     * @param chatId 会话标识
     * @return 带 `citations` 的回答
     */
    public RagAnswer resolve(List<String> deltas, List<RetrievedChunk> hits, Long chatId) {
        return resolve(deltas, hits, chatId, false, null);
    }

    /**
     * 带降级信息的重载。
     *
     * @param deltas        流式分片
     * @param hits          本次检索集合
     * @param chatId        会话标识
     * @param degraded      是否走了降级链第三级（全文检索兜底）
     * @param degradeReason 降级原因（未降级传 {@code null}）
     * @return 带 `citations` 的回答
     */
    public RagAnswer resolve(List<String> deltas, List<RetrievedChunk> hits, Long chatId,
                             boolean degraded, String degradeReason) {
        String content = deltas == null ? "" : String.join("", deltas);
        List<RetrievedChunk> evidence = hits == null ? List.of() : hits;
        Set<Integer> modelNumbers = new LinkedHashSet<>();
        Matcher m = CITATION.matcher(content);
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1));
            if (idx >= 1 && idx <= evidence.size()) {
                modelNumbers.add(idx);
            }
            // ★ 越界编号直接丢弃：模型编造的引用不进 citations（这是"杜绝编造参考文献"的机器化）
        }
        List<Citation> citations = new ArrayList<>();
        if (!modelNumbers.isEmpty()) {
            for (int idx : modelNumbers) {
                citations.add(citation(evidence.get(idx - 1), true));
            }
        } else {
            // 模型没给编号 ⇒ 回填候选依据，但**必须标成非模型引用**
            for (int i = 1; i <= Math.min(evidence.size(), BACKFILL_LIMIT); i++) {
                citations.add(citation(evidence.get(i - 1), false));
            }
        }
        return new RagAnswer(chatId, content, citations, degraded, degradeReason, false);
    }

    private static Citation citation(RetrievedChunk c, boolean modelCited) {
        return new Citation(c.materialId(), c.materialName(), c.chapter(), c.pageNo(),
                snippet(c.content()), modelCited);
    }

    /** 片段摘录（截断到 120 字符，避免引用卡片过长）。 */
    static String snippet(String content) {
        if (content == null) {
            return "";
        }
        String s = content.strip();
        return s.length() <= 120 ? s : s.substring(0, 120) + "…";
    }
}

package com.zhikeban.bishe.rag;

import java.util.List;

/**
 * 一次 RAG 执行的**完整结果**：回答 + 逐阶段留痕。
 *
 * <p>★ 为什么把 trace 放进返回值：{@link RagOrchestrator} 是单例 Bean，早期版本把 trace 存在
 * 实例字段里（`traces.clear()` + `synchronized run()`）——那等于"所有用户的问答全局串行，
 * 并且 A 的留痕会被 B 覆盖"。trace 是**单次调用**的数据，只能随调用走。
 *
 * @param answer 回答（正文 / 引用 / 降级信息）
 * @param traces 本次调用的逐阶段留痕（按执行顺序；不可变副本）
 */
public record RagResult(RagAnswer answer, List<RagTrace> traces) {

    public RagResult {
        traces = traces == null ? List.of() : List.copyOf(traces);
    }
}

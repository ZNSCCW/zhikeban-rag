package com.zhikeban.bishe.vector;

/**
 * 检索查询条件**类型占位**（`ENG-011` 任务③；被详设 §3.4 的 {@code VectorStore#search} 引用）。
 *
 * <p>★ 本类型**只是占位**：字段**留给 {@code MVP 二}** 按详设补（`§ENG-011` 裁决 `P1`：
 * 详设**未给**本类型的字段 ⇒ 本单**不自行设计字段**）。
 * ★ 语义锚（详设 §3.4 的 {@code search} 行 ＋ 其后的边界说明）：含查询文本的向量、
 * 课程范围（★ **只做课程级预过滤**）与返回条数。
 */
public record SearchQuery() {
}

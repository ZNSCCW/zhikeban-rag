package com.zhikeban.bishe.vector;

/**
 * 检索命中**类型占位**（`ENG-011` 任务③；被详设 §3.4 的 {@code VectorStore#search} 引用）。
 *
 * <p>★ 本类型**只是占位**：字段**留给 {@code MVP 二}** 按详设补（`§ENG-011` 裁决 `P1`：
 * 详设**未给**本类型的字段 ⇒ 本单**不自行设计字段**）。
 * ★ 语义锚（详设 §3.4 的 {@code search} 行）：**必须带原始相似度分数**（不是只给标识）。
 */
public record SearchHit() {
}

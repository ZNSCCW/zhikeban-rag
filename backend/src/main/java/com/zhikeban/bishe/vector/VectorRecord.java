package com.zhikeban.bishe.vector;

/**
 * 向量记录**类型占位**（`ENG-011` 任务③；被详设 §3.4 的 {@code VectorStore} 引用）。
 *
 * <p>★ 本类型**只是占位**：字段**留给 {@code MVP 二}** 按详设补（`§ENG-011` 裁决 `P1`：
 * 详设**未给**本类型的字段 ⇒ 本单**不自行设计字段**，只保证"有声明、不是空文件"）。
 * ★ 语义锚（详设 §3.4 的 {@code upsert} 行）：以分片标识为唯一键，课程标识、维度、
 * 元数据一并写入。
 */
public record VectorRecord() {
}

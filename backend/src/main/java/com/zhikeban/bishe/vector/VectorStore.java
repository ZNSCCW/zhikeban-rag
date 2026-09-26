package com.zhikeban.bishe.vector;

import java.util.List;

/**
 * 向量存储**接口占位**（`ENG-009` 边界 (a)：**只留接口占位、不接通**）。
 *
 * <p>★★ 与大模型调用占位同属"边界 (a)"的两个占位之一（`STANDARDS.md` §ENG-009 的
 * `P2` 甲案）。本单**不接** {@code TB-27}（Oracle 原生 {@code VECTOR}）也不接
 * {@code TB-28}（MySQL 兜底 {@code BLOB}）—— 那属向量检索，**本单推后**。
 *
 * <p>★ 边界纪律：本文件里**不写**任何相似度 / 距离 SQL 或函数（`R5` 判据），
 * 也**不出现** {@code @Component} 等装配标记（`R3` 判据）。
 */
public interface VectorStore {

    /**
     * 相似片段检索（占位签名）。
     *
     * @param courseId 课程范围（权限过滤下推到存储层）
     * @param query    查询向量
     * @param topK     返回条数
     * @return 命中片段的内部标识列表
     */
    List<String> retrieve(long courseId, float[] query, int topK);
}

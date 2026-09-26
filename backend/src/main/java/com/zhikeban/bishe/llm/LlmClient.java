package com.zhikeban.bishe.llm;

/**
 * 大模型调用**接口占位**（`ENG-009` 边界 (a)：**只留接口占位、不接通**）。
 *
 * <p>★★ 本文件是**正面要求**的落点（`STANDARDS.md` §ENG-009 的 `P2` 裁决走**甲案**）：
 * "留占位"是正面要求、"不接通"是负面约束，**两句都要落地**。因此：
 * <ul>
 *   <li>{@code R1} 要求本接口文件**恰 1 个**（与向量存储占位一起恰 2 个）；</li>
 *   <li>{@code R3} 要求**没有任何**非占位文件注入 / 装配本类型；</li>
 *   <li>{@code R4} 要求**没有任何**非占位文件调用生成类方法。</li>
 * </ul>
 * ⇒ 本单**不提供任何实现类、不加 {@code @Component}/{@code @Service}、不注册 Bean**。
 * 真正的实现（本地优先 Ollama + API 备选）属 `MVP 二` 的 RAG 生成链路，**本单推后**。
 */
public interface LlmClient {

    /**
     * 单轮生成（占位签名，供后续接线时对齐）。
     *
     * @param prompt 提示词
     * @return 模型回复文本
     */
    String generate(String prompt);
}

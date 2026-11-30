package com.zhikeban.bishe.rag;

/**
 * 引用卡片。
 *
 * <p>★ 这是"**引用溯源**"的落地形态：引用**不是模型自由生成**，而是由检索层回填的
 * 结构化元数据（`material_id + chapter + page + 片段摘录`），模型只负责"指向哪个编号"。
 *
 * @param materialId   资料标识
 * @param materialName 资料名
 * @param chapter      章节
 * @param pageNo       页码
 * @param snippet      片段摘录
 * @param modelCited   {@code true} = 模型在正文里写了 {@code [n]} 主动引用；
 *                     {@code false} = 模型一个编号都没写，由服务端**回填**的候选依据片段。
 *                     两者必须区分：回填只说明"这些片段被检索到了"，**不说明模型用了它们**。
 */
public record Citation(Long materialId, String materialName, String chapter,
                       Integer pageNo, String snippet, boolean modelCited) {
}

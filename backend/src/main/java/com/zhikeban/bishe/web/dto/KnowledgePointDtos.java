package com.zhikeban.bishe.web.dto;

/** 知识点入参（出参直接复用实体，与既有控制器风格一致）。 */
public final class KnowledgePointDtos {

    private KnowledgePointDtos() {
    }

    /**
     * 新建知识点。
     *
     * @param name        名称（必填）
     * @param parentId    父节点（可空；必须属于同一门课）
     * @param description 说明（可空）
     */
    public record KpCommand(String name, Long parentId, String description) {
    }
}

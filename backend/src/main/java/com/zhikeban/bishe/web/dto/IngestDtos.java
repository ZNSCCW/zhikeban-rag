package com.zhikeban.bishe.web.dto;

import java.util.List;

/**
 * 资料入库与选课对外契约。
 *
 * <p>★ "入库"= **纯文本 → 切片 → 嵌入 → 写向量**。本仓库不做 PDF/PPT 二进制解析
 * （那需要额外的解析依赖与 OCR 兜底），文本由前端粘贴或调用方自行抽取后传入。
 */
public final class IngestDtos {

    private IngestDtos() {
    }

    /**
     * 入库请求。
     *
     * @param text    资料纯文本（必需，长度上限见配置）
     * @param chapter 章节标记（可选；写入每个切片的 {@code chapter} 列）
     */
    public record IngestRequest(String text, String chapter) {
    }

    /**
     * 入库结果。
     *
     * @param materialId  资料标识
     * @param chunks      写入的切片数
     * @param embedded    成功写入的向量数
     * @param dim         向量维度（应与库中 {@code dim} 同值）
     * @param charCount   入库正文字符数
     * @param parseStatus {@code material.parse_status} 写入后的值（1 = 成功）
     */
    public record IngestResult(Long materialId, int chunks, int embedded, int dim,
                               int charCount, int parseStatus) {
    }

    /** 切片预览。 */
    public record ChunkPreview(Long id, Integer chunkIndex, String chapter, Integer pageNo, String preview) {
    }

    /** 切片列表。 */
    public record ChunkList(Long materialId, int count, List<ChunkPreview> chunks) {
    }

    /** 加入课程请求。 */
    public record JoinRequest(String inviteCode) {
    }

    /**
     * 加入课程结果。
     *
     * @param joined 是否新加入（{@code false} 表示本来就是成员）
     */
    public record JoinResult(Long courseId, String name, String role, boolean joined) {
    }
}

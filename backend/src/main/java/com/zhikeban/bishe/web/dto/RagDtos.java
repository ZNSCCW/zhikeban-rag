package com.zhikeban.bishe.web.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * RAG 问答对外契约（`/api/rag/**`）。
 *
 * <p>★ 字段名就是前端契约：改这里等于改接口，前后端必须同一发布里一起改。
 */
public final class RagDtos {

    private RagDtos() {
    }

    /**
     * 提问请求。
     *
     * @param courseId 课程标识（决定检索范围与权限）
     * @param question 问题正文
     * @param chatId   续聊的会话标识（新会话传 {@code null}）
     */
    public record AskRequest(Long courseId, String question, Long chatId) {
    }

    /**
     * 引用卡片。
     *
     * @param modelCited {@code true} = 模型在正文里写了该编号；{@code false} = 服务端回填的候选依据
     */
    public record CitationView(Long materialId, String materialName, String chapter,
                               Integer pageNo, String snippet, boolean modelCited) {
    }

    /** 单阶段留痕。 */
    public record TraceView(String label, String stage, boolean ok, String detail, long ms) {
    }

    /**
     * 回答。
     *
     * @param chatId        会话标识（新会话已落库）
     * @param messageId     助手消息主键
     * @param content       回答正文（含 {@code [n]} 引用编号）
     * @param degraded      是否降级（本地/API 均不可用 ⇒ 全文检索兜底）
     * @param degradeReason 降级原因
     * @param traces        逐阶段留痕
     */
    public record AskResponse(Long chatId, Long messageId, String content, List<CitationView> citations,
                              boolean degraded, String degradeReason, List<TraceView> traces) {
    }

    /** 会话摘要。 */
    public record ChatSummary(Long id, Long courseId, String title, LocalDateTime createdAt) {
    }

    /** 单条消息。 */
    public record MessageView(Long id, String role, String content,
                              List<CitationView> citations, LocalDateTime createdAt) {
    }

    /** 会话详情（按时间正序的消息）。 */
    public record ChatDetail(Long id, Long courseId, String title, List<MessageView> messages) {
    }
}

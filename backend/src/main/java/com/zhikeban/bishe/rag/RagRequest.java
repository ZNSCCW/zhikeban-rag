package com.zhikeban.bishe.rag;

import java.util.List;

/**
 * RAG 请求（`ENG-012` 任务①；详设 §4.3.2 的 {@code RagRequest}）。
 *
 * @param courseId 课程标识（检索范围 ＋ 权限过滤的课程级白名单）
 * @param chatId   会话标识（引用回填落 `TB-19` 用；可为 {@code null}）
 * @param userId   提问用户（成员级权限过滤的主体）
 * @param question 提问正文
 * @param stream   是否流式（本单链路一律按流式组织，标志位留给接口层）
 * @param history  最近若干轮历史对话（按时间正序，每条为一轮对话文本；空表表示首问）
 */
public record RagRequest(Long courseId, Long chatId, Long userId, String question, boolean stream,
                         List<String> history) {

    public RagRequest {
        history = history == null ? List.of() : List.copyOf(history);
    }

    /** 兼容无历史上下文的调用方（首问 / 冒烟脚本 / 单测）。 */
    public RagRequest(Long courseId, Long chatId, Long userId, String question, boolean stream) {
        this(courseId, chatId, userId, question, stream, List.of());
    }
}

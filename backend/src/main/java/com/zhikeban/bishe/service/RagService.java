package com.zhikeban.bishe.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhikeban.bishe.domain.entity.AiChat;
import com.zhikeban.bishe.domain.entity.AiMessage;
import com.zhikeban.bishe.mapper.AiChatMapper;
import com.zhikeban.bishe.mapper.AiMessageMapper;
import com.zhikeban.bishe.rag.Citation;
import com.zhikeban.bishe.rag.RagOrchestrator;
import com.zhikeban.bishe.rag.RagRequest;
import com.zhikeban.bishe.rag.RagResult;
import com.zhikeban.bishe.rag.RagTrace;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.RagDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 问答服务：**把 RAG 链路接到 HTTP 与数据库**（这是本轮最关键的一处补全）。
 *
 * <p>★ 职责边界：
 * <ol>
 *   <li>入口鉴权：必须是课程成员（{@link CourseService#requireMember}）——链路里
 *       {@code PermissionFilter} 还会再过滤一次，两层都要有，不能互相替代；</li>
 *   <li>会话归属：续聊必须校验会话属于当前用户、且课程一致（防"猜 id 读别人对话"）；</li>
 *   <li>落库：`TB-18 ai_chat` / `TB-19 ai_message`，引用卡片以 JSON 存入 `citations` 列。</li>
 * </ol>
 *
 * <p>★ 顺序：**先跑链路再落库**。生成失败时返回错误，不留下"用户问了但没答"的半截会话。
 */
@Service
public class RagService {

    private static final Logger log = LoggerFactory.getLogger(RagService.class);

    /** 会话标题取首问前若干字。 */
    private static final int TITLE_CHARS = 40;

    /** 多轮上下文保留轮数（与 {@code PromptAssembler} 详设口径一致：最近 5 轮）。 */
    private static final int HISTORY_TURNS = 5;

    /** 单条历史消息截断上限，防止超长回答撑爆模型上下文。 */
    private static final int HISTORY_MSG_MAX_CHARS = 500;

    private final RagOrchestrator orchestrator;
    private final CourseService courseService;
    private final AiChatMapper chatMapper;
    private final AiMessageMapper messageMapper;
    private final ObjectMapper objectMapper;

    public RagService(RagOrchestrator orchestrator, CourseService courseService,
                      AiChatMapper chatMapper, AiMessageMapper messageMapper, ObjectMapper objectMapper) {
        this.orchestrator = orchestrator;
        this.courseService = courseService;
        this.chatMapper = chatMapper;
        this.messageMapper = messageMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 提问。
     *
     * @param userId 当前登录用户（取自令牌）
     * @param req    课程 / 问题 / 可选会话
     * @return 回答 + 引用 + 留痕
     */
    public RagDtos.AskResponse ask(Long userId, RagDtos.AskRequest req) {
        if (req == null || req.courseId() == null) {
            throw ApiException.badRequest("courseId 不能为空");
        }
        if (req.question() == null || req.question().isBlank()) {
            throw ApiException.badRequest("提问不能为空");
        }
        String question = req.question().strip();
        courseService.requireMember(req.courseId(), userId);
        boolean isContinuation = req.chatId() != null;
        AiChat chat = resolveChat(userId, req.courseId(), req.chatId(), question);
        List<String> history = isContinuation ? loadRecentHistory(chat.getId()) : List.of();

        RagResult result = orchestrator.run(new RagRequest(req.courseId(), chat.getId(), userId, question, true, history));

        LocalDateTime now = LocalDateTime.now();
        saveMessage(chat.getId(), "user", question, null, now);
        List<RagDtos.CitationView> citations = toViews(result.answer().citations());
        AiMessage assistant = saveMessage(chat.getId(), "assistant", result.answer().content(), citations, now);
        touchChat(chat, now);

        List<RagDtos.TraceView> traces = new ArrayList<>(result.traces().size());
        for (RagTrace t : result.traces()) {
            traces.add(new RagDtos.TraceView(t.label(), t.stage(), t.ok(), t.detail(), t.ms()));
        }
        return new RagDtos.AskResponse(chat.getId(), assistant.getId(), result.answer().content(),
                citations, result.answer().degraded(), result.answer().degradeReason(), traces);
    }

    /** 我的会话列表（按课程过滤）。 */
    public List<RagDtos.ChatSummary> chats(Long userId, Long courseId) {
        if (courseId == null) {
            throw ApiException.badRequest("courseId 不能为空");
        }
        courseService.requireMember(courseId, userId);
        List<AiChat> rows = chatMapper.selectList(Wrappers.<AiChat>lambdaQuery()
                .eq(AiChat::getUserId, userId)
                .eq(AiChat::getCourseId, courseId)
                .orderByDesc(AiChat::getId)
                .last("LIMIT 50"));
        List<RagDtos.ChatSummary> out = new ArrayList<>(rows.size());
        for (AiChat c : rows) {
            out.add(new RagDtos.ChatSummary(c.getId(), c.getCourseId(), c.getTitle(), c.getCreatedAt()));
        }
        return out;
    }

    /** 会话详情（只能看自己的）。 */
    public RagDtos.ChatDetail chat(Long userId, Long chatId) {
        AiChat chat = chatMapper.selectById(chatId);
        if (chat == null) {
            throw ApiException.notFound("会话不存在：" + chatId);
        }
        if (!chat.getUserId().equals(userId)) {
            throw ApiException.forbidden("无权查看他人的会话");
        }
        List<AiMessage> rows = messageMapper.selectList(Wrappers.<AiMessage>lambdaQuery()
                .eq(AiMessage::getChatId, chatId)
                .orderByAsc(AiMessage::getId));
        List<RagDtos.MessageView> messages = new ArrayList<>(rows.size());
        for (AiMessage m : rows) {
            messages.add(new RagDtos.MessageView(m.getId(), m.getRole(), m.getContent(),
                    parseCitations(m.getCitations()), m.getCreatedAt()));
        }
        return new RagDtos.ChatDetail(chat.getId(), chat.getCourseId(), chat.getTitle(), messages);
    }

    /** 解析会话：{@code chatId == null} 则新建；否则校验归属与课程一致。 */
    private AiChat resolveChat(Long userId, Long courseId, Long chatId, String question) {
        if (chatId == null) {
            AiChat chat = new AiChat();
            chat.setUserId(userId);
            chat.setCourseId(courseId);
            chat.setTitle(question.length() <= TITLE_CHARS ? question : question.substring(0, TITLE_CHARS) + "…");
            LocalDateTime now = LocalDateTime.now();
            chat.setCreatedAt(now);
            chat.setUpdatedAt(now);
            chat.setDeleted(0);
            chatMapper.insert(chat);
            return chat;
        }
        AiChat chat = chatMapper.selectById(chatId);
        if (chat == null) {
            throw ApiException.notFound("会话不存在：" + chatId);
        }
        if (!chat.getUserId().equals(userId)) {
            throw ApiException.forbidden("无权在他人的会话里提问");
        }
        if (!chat.getCourseId().equals(courseId)) {
            throw ApiException.badRequest("会话与课程不匹配：chat.courseId=" + chat.getCourseId()
                    + "，请求 courseId=" + courseId);
        }
        return chat;
    }

    /**
     * 读取同一会话最近 {@value #HISTORY_TURNS} 轮历史对话（按时间正序组装为“用户/助手”问答对）。
     * 续聊时传给 {@link RagOrchestrator}，避免多轮对话上下文丢失。
     */
    private List<String> loadRecentHistory(Long chatId) {
        List<AiMessage> recentDesc = messageMapper.selectList(Wrappers.<AiMessage>lambdaQuery()
                .eq(AiMessage::getChatId, chatId)
                .orderByDesc(AiMessage::getId)
                .last("LIMIT " + (HISTORY_TURNS * 2)));
        if (recentDesc == null || recentDesc.isEmpty()) {
            return List.of();
        }
        List<AiMessage> ordered = new ArrayList<>(recentDesc);
        Collections.reverse(ordered);

        List<String> turns = new ArrayList<>();
        String pendingUser = null;
        for (AiMessage m : ordered) {
            if (m == null || m.getContent() == null || m.getContent().isBlank()) {
                continue;
            }
            String content = truncateHistory(m.getContent().strip());
            if ("user".equalsIgnoreCase(m.getRole())) {
                if (pendingUser != null) {
                    turns.add("用户：" + pendingUser);
                }
                pendingUser = content;
            } else if ("assistant".equalsIgnoreCase(m.getRole())) {
                if (pendingUser != null) {
                    turns.add("用户：" + pendingUser + "\n助手：" + content);
                    pendingUser = null;
                } else {
                    turns.add("助手：" + content);
                }
            }
        }
        if (pendingUser != null) {
            turns.add("用户：" + pendingUser);
        }
        if (turns.size() > HISTORY_TURNS) {
            return List.copyOf(turns.subList(turns.size() - HISTORY_TURNS, turns.size()));
        }
        return List.copyOf(turns);
    }

    private static String truncateHistory(String text) {
        if (text.length() <= HISTORY_MSG_MAX_CHARS) {
            return text;
        }
        return text.substring(0, HISTORY_MSG_MAX_CHARS) + "…";
    }

    private AiMessage saveMessage(Long chatId, String role, String content,
                                  List<RagDtos.CitationView> citations, LocalDateTime now) {
        AiMessage m = new AiMessage();
        m.setChatId(chatId);
        m.setRole(role);
        m.setContent(content == null ? "" : content);
        if (citations != null) {
            try {
                m.setCitations(objectMapper.writeValueAsString(citations));
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                log.warn("引用序列化失败（按空引用落库）：{}", e.getMessage());
            }
        }
        m.setCacheHit(0);
        m.setCreatedAt(now);
        m.setDeleted(0);
        messageMapper.insert(m);
        return m;
    }

    private void touchChat(AiChat chat, LocalDateTime now) {
        chat.setUpdatedAt(now);
        chatMapper.updateById(chat);
    }

    private List<RagDtos.CitationView> toViews(List<Citation> citations) {
        if (citations == null || citations.isEmpty()) {
            return List.of();
        }
        List<RagDtos.CitationView> out = new ArrayList<>(citations.size());
        for (Citation c : citations) {
            out.add(new RagDtos.CitationView(c.materialId(), c.materialName(), c.chapter(),
                    c.pageNo(), c.snippet(), c.modelCited()));
        }
        return out;
    }

    private List<RagDtos.CitationView> parseCitations(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<RagDtos.CitationView>>() {
            });
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            log.warn("历史消息的引用 JSON 解析失败（按空引用返回）：{}", e.getMessage());
            return List.of();
        }
    }
}

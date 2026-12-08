package com.zhikeban.bishe.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhikeban.bishe.domain.entity.AiChat;
import com.zhikeban.bishe.domain.entity.AiMessage;
import com.zhikeban.bishe.mapper.AiChatMapper;
import com.zhikeban.bishe.mapper.AiMessageMapper;
import com.zhikeban.bishe.rag.Citation;
import com.zhikeban.bishe.rag.RagAnswer;
import com.zhikeban.bishe.rag.RagOrchestrator;
import com.zhikeban.bishe.rag.RagRequest;
import com.zhikeban.bishe.rag.RagResult;
import com.zhikeban.bishe.rag.RagTrace;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.RagDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * `RagService` 单测——把 RAG 链路接到 HTTP 与 `TB-18/TB-19` 的那一层：
 * **入口鉴权、会话归属、消息落库、引用 JSON 往返**。
 */
class RagServiceTest {

    private RagOrchestrator orchestrator;
    private CourseService courseService;
    private AiChatMapper chatMapper;
    private AiMessageMapper messageMapper;
    private RagService service;
    private final AtomicLong idSeq = new AtomicLong(100);

    @BeforeEach
    void setUp() {
        orchestrator = mock(RagOrchestrator.class);
        courseService = mock(CourseService.class);
        chatMapper = mock(AiChatMapper.class);
        messageMapper = mock(AiMessageMapper.class);
        service = new RagService(orchestrator, courseService, chatMapper, messageMapper, new ObjectMapper());

        doAnswer(invocation -> {
            AiChat c = invocation.getArgument(0);
            c.setId(12L);
            return 1;
        }).when(chatMapper).insert(any(AiChat.class));
        doAnswer(invocation -> {
            AiMessage m = invocation.getArgument(0);
            m.setId(idSeq.incrementAndGet());
            return 1;
        }).when(messageMapper).insert(any(AiMessage.class));

        when(orchestrator.run(any())).thenReturn(new RagResult(
                new RagAnswer(12L, "余弦相似度是…[1]", List.of(
                        new Citation(3L, "第1章.pdf", "第1章", 2, "余弦…", true)),
                        false, null, false),
                List.of(new RagTrace("① 提问受理", "VALIDATE", true, "ok", 1L))));
    }

    private static RagDtos.AskRequest ask(Long courseId, String question, Long chatId) {
        return new RagDtos.AskRequest(courseId, question, chatId);
    }

    @Test
    void askChecksMembershipThenPersistsChatAndBothMessages() {
        RagDtos.AskResponse resp = service.ask(7L, ask(2L, "余弦相似度怎么定义？", null));

        verify(courseService).requireMember(2L, 7L);
        assertThat(resp.chatId()).isEqualTo(12L);
        assertThat(resp.content()).isEqualTo("余弦相似度是…[1]");
        assertThat(resp.citations()).hasSize(1);
        assertThat(resp.citations().get(0).modelCited()).isTrue();
        assertThat(resp.traces()).hasSize(1);
        assertThat(resp.messageId()).isGreaterThan(0L);

        ArgumentCaptor<AiChat> chat = ArgumentCaptor.forClass(AiChat.class);
        verify(chatMapper).insert(chat.capture());
        assertThat(chat.getValue().getUserId()).isEqualTo(7L);
        assertThat(chat.getValue().getCourseId()).isEqualTo(2L);
        assertThat(chat.getValue().getTitle()).isEqualTo("余弦相似度怎么定义？");

        ArgumentCaptor<AiMessage> messages = ArgumentCaptor.forClass(AiMessage.class);
        verify(messageMapper, org.mockito.Mockito.times(2)).insert(messages.capture());
        assertThat(messages.getAllValues()).extracting(AiMessage::getRole).containsExactly("user", "assistant");
        assertThat(messages.getAllValues().get(1).getCitations()).contains("第1章.pdf");
        verify(chatMapper).updateById(any(AiChat.class));
    }

    @Test
    void askRequiresCourseMembership() {
        doThrow(ApiException.forbidden("非课程成员")).when(courseService).requireMember(2L, 7L);

        assertThatThrownBy(() -> service.ask(7L, ask(2L, "问题", null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
        verify(chatMapper, never()).insert(any(AiChat.class));
        verify(orchestrator, never()).run(any());
    }

    @Test
    void askRejectsBlankQuestionAndMissingCourse() {
        assertThatThrownBy(() -> service.ask(7L, ask(2L, "   ", null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.ask(7L, ask(null, "问题", null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
        verify(orchestrator, never()).run(any());
    }

    @Test
    void continuationReusesTheOwnedChat() {
        AiChat existing = chat(12L, 7L, 2L);
        when(chatMapper.selectById(12L)).thenReturn(existing);

        RagDtos.AskResponse resp = service.ask(7L, ask(2L, "追问", 12L));

        assertThat(resp.chatId()).isEqualTo(12L);
        verify(chatMapper, never()).insert(any(AiChat.class));
        verify(messageMapper, org.mockito.Mockito.times(2)).insert(any(AiMessage.class));
    }

    @Test
    void continuationInSomeoneElsesChatIsForbidden() {
        when(chatMapper.selectById(12L)).thenReturn(chat(12L, 99L, 2L));

        assertThatThrownBy(() -> service.ask(7L, ask(2L, "追问", 12L)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
        verify(orchestrator, never()).run(any());
    }

    @Test
    void continuationWithMismatchedCourseIsRejected() {
        when(chatMapper.selectById(12L)).thenReturn(chat(12L, 7L, 3L));

        assertThatThrownBy(() -> service.ask(7L, ask(2L, "追问", 12L)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void continuationOfAMissingChatIs404() {
        when(chatMapper.selectById(12L)).thenReturn(null);

        assertThatThrownBy(() -> service.ask(7L, ask(2L, "追问", 12L)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(404));
    }

    @Test
    void chatsAreScopedToTheUserAndCourse() {
        when(chatMapper.selectList(any())).thenReturn(List.of(chat(12L, 7L, 2L)));

        List<RagDtos.ChatSummary> chats = service.chats(7L, 2L);

        assertThat(chats).hasSize(1);
        assertThat(chats.get(0).id()).isEqualTo(12L);
        verify(courseService).requireMember(2L, 7L);
    }

    @Test
    void chatsRequireACourseId() {
        assertThatThrownBy(() -> service.chats(7L, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void chatDetailParsesCitationJsonBack() {
        when(chatMapper.selectById(12L)).thenReturn(chat(12L, 7L, 2L));
        AiMessage assistant = new AiMessage();
        assistant.setId(44L);
        assistant.setChatId(12L);
        assistant.setRole("assistant");
        assistant.setContent("答案[1]");
        assistant.setCitations("[{\"materialId\":3,\"materialName\":\"第1章.pdf\",\"chapter\":\"第1章\","
                + "\"pageNo\":2,\"snippet\":\"余弦\",\"modelCited\":false}]");
        when(messageMapper.selectList(any())).thenReturn(List.of(assistant));

        RagDtos.ChatDetail detail = service.chat(7L, 12L);

        assertThat(detail.messages()).hasSize(1);
        assertThat(detail.messages().get(0).citations()).hasSize(1);
        assertThat(detail.messages().get(0).citations().get(0).modelCited()).isFalse();
    }

    @Test
    void chatDetailRejectsOtherUsersAndMissingChats() {
        when(chatMapper.selectById(12L)).thenReturn(chat(12L, 99L, 2L));
        assertThatThrownBy(() -> service.chat(7L, 12L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));

        when(chatMapper.selectById(13L)).thenReturn(null);
        assertThatThrownBy(() -> service.chat(7L, 13L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(404));
    }

    @Test
    void malformedCitationJsonDoesNotBreakHistoryReading() {
        when(chatMapper.selectById(12L)).thenReturn(chat(12L, 7L, 2L));
        AiMessage broken = new AiMessage();
        broken.setId(44L);
        broken.setRole("assistant");
        broken.setContent("x");
        broken.setCitations("{not-json");
        when(messageMapper.selectList(any())).thenReturn(List.of(broken));

        assertThat(service.chat(7L, 12L).messages().get(0).citations()).isEmpty();
    }

    private static AiChat chat(Long id, Long userId, Long courseId) {
        AiChat c = new AiChat();
        c.setId(id);
        c.setUserId(userId);
        c.setCourseId(courseId);
        c.setTitle("会话");
        return c;
    }

    @Test
    void askIgnoresNullCitationsFromTheChain() {
        when(orchestrator.run(any())).thenReturn(new RagResult(
                new RagAnswer(12L, "无引用", null, true, "本地模型不可用", false),
                List.of()));

        RagDtos.AskResponse resp = service.ask(7L, ask(2L, "问题", null));

        assertThat(resp.citations()).isEmpty();
        assertThat(resp.degraded()).isTrue();
        assertThat(resp.degradeReason()).isEqualTo("本地模型不可用");
        verify(messageMapper, org.mockito.Mockito.times(2)).insert(any(AiMessage.class));
        verify(messageMapper, never()).selectList(any());
    }

    @Test
    void continuationLoadsRecentHistoryInChronologicalOrder() {
        when(chatMapper.selectById(12L)).thenReturn(chat(12L, 7L, 2L));
        AiMessage u1 = msg(1L, "user", "第一问");
        AiMessage a1 = msg(2L, "assistant", "第一答");
        AiMessage u2 = msg(3L, "user", "第二问");
        AiMessage a2 = msg(4L, "assistant", "第二答");
        // 按 id DESC 查询返回，loadRecentHistory 应反转为时间正序并配对成轮次
        when(messageMapper.selectList(any())).thenReturn(List.of(a2, u2, a1, u1));

        service.ask(7L, ask(2L, "第三问", 12L));

        ArgumentCaptor<RagRequest> captor = ArgumentCaptor.forClass(RagRequest.class);
        verify(orchestrator).run(captor.capture());
        assertThat(captor.getValue().history()).containsExactly(
                "用户：第一问\n助手：第一答",
                "用户：第二问\n助手：第二答");
    }

    private static AiMessage msg(Long id, String role, String content) {
        AiMessage m = new AiMessage();
        m.setId(id);
        m.setChatId(12L);
        m.setRole(role);
        m.setContent(content);
        return m;
    }
}

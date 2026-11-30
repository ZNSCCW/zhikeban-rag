package com.zhikeban.bishe.controller;

import com.zhikeban.bishe.security.LoginUser;
import com.zhikeban.bishe.service.RagService;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.RagDtos;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * **智能问答端点**（`/api/rag/**`）—— RAG 链路的对外入口。
 *
 * <table>
 *   <caption>端点</caption>
 *   <tr><td>{@code POST /api/rag/ask}</td><td>提问（检索 + 生成 + 引用 + 留痕，落库）</td></tr>
 *   <tr><td>{@code GET  /api/rag/chats?courseId=}</td><td>我的会话列表</td></tr>
 *   <tr><td>{@code GET  /api/rag/chats/{id}}</td><td>会话详情（只能看自己的）</td></tr>
 * </table>
 *
 * <p>★ 鉴权在 {@link RagService}：非课程成员一律 403；续聊只能接自己的会话。
 * ★ 生成耗时通常在数秒级（本地 7B 模型约 5 秒），调用方超时不要按 10 秒设。
 */
@RestController
@RequestMapping("/api/rag")
public class RagController {

    private final RagService ragService;

    public RagController(RagService ragService) {
        this.ragService = ragService;
    }

    /** 提问。 */
    @PostMapping("/ask")
    public RagDtos.AskResponse ask(@RequestBody RagDtos.AskRequest req,
                                   @AuthenticationPrincipal LoginUser principal) {
        return ragService.ask(requireUserId(principal), req);
    }

    /** 我的会话列表。 */
    @GetMapping("/chats")
    public List<RagDtos.ChatSummary> chats(@RequestParam("courseId") Long courseId,
                                           @AuthenticationPrincipal LoginUser principal) {
        return ragService.chats(requireUserId(principal), courseId);
    }

    /** 会话详情。 */
    @GetMapping("/chats/{id}")
    public RagDtos.ChatDetail chat(@PathVariable("id") Long id,
                                   @AuthenticationPrincipal LoginUser principal) {
        return ragService.chat(requireUserId(principal), id);
    }

    private Long requireUserId(LoginUser principal) {
        if (principal == null) {
            throw ApiException.unauthorized("未认证：请先登录");
        }
        return principal.getUserId();
    }
}

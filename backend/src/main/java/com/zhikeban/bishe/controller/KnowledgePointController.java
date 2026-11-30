package com.zhikeban.bishe.controller;

import com.zhikeban.bishe.domain.entity.KnowledgePoint;
import com.zhikeban.bishe.security.LoginUser;
import com.zhikeban.bishe.service.KnowledgePointService;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.KnowledgePointDtos.KpCommand;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识点端点（错题本 / 学情统计的前置数据）。
 *
 * <table>
 *   <caption>端点</caption>
 *   <tr><td>{@code GET  /api/courses/{courseId}/knowledge-points}</td><td>列表（课程成员）</td></tr>
 *   <tr><td>{@code POST /api/courses/{courseId}/knowledge-points}</td><td>新建（仅授课教师）</td></tr>
 * </table>
 */
@RestController
@RequestMapping("/api/courses/{courseId}/knowledge-points")
public class KnowledgePointController {

    private final KnowledgePointService knowledgePointService;

    public KnowledgePointController(KnowledgePointService knowledgePointService) {
        this.knowledgePointService = knowledgePointService;
    }

    /** 列表。 */
    @GetMapping
    public List<KnowledgePoint> list(@PathVariable("courseId") Long courseId,
                                     @AuthenticationPrincipal LoginUser principal) {
        return knowledgePointService.list(courseId, requireUserId(principal));
    }

    /** 新建。 */
    @PostMapping
    public KnowledgePoint create(@PathVariable("courseId") Long courseId,
                                 @RequestBody KpCommand cmd,
                                 @AuthenticationPrincipal LoginUser principal) {
        return knowledgePointService.create(courseId, requireUserId(principal), cmd);
    }

    private Long requireUserId(LoginUser principal) {
        if (principal == null) {
            throw ApiException.unauthorized("未认证：请先登录");
        }
        return principal.getUserId();
    }
}

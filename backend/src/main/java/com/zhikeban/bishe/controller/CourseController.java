package com.zhikeban.bishe.controller;

import com.zhikeban.bishe.domain.entity.Course;
import com.zhikeban.bishe.security.LoginUser;
import com.zhikeban.bishe.service.CourseService;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.IngestDtos;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 课程端点。
 *
 * <table>
 *   <caption>端点</caption>
 *   <tr><td>{@code GET  /api/courses}</td><td>列表（可选 {@code ?teacherId=}）</td></tr>
 *   <tr><td>{@code POST /api/courses}</td><td>新建（教师 = 登录用户，邀请码服务端生成）</td></tr>
 *   <tr><td>{@code POST /api/courses/join}</td><td>按邀请码加入课程</td></tr>
 *   <tr><td>{@code GET  /api/courses/{id}}</td><td>详情</td></tr>
 *   <tr><td>{@code PUT|PATCH /api/courses/{id}}</td><td>改基本信息（仅授课教师）</td></tr>
 *   <tr><td>{@code DELETE /api/courses/{id}}</td><td>逻辑删除（仅授课教师）</td></tr>
 * </table>
 *
 * <p>★ 授权：新建 / 加入凭登录态；改删由 {@link CourseService} 校验授课教师。
 */
@RestController
@RequestMapping("/api/courses")
public class CourseController {

    private final CourseService courseService;

    public CourseController(CourseService courseService) {
        this.courseService = courseService;
    }

    /** 列表（非授课教师的课程自动隐藏邀请码）。 */
    @GetMapping
    public List<Course> list(@RequestParam(value = "teacherId", required = false) Long teacherId,
                             @AuthenticationPrincipal LoginUser principal) {
        return courseService.list(teacherId, principal == null ? null : principal.getUserId());
    }

    /** 新建。 */
    @PostMapping
    public Course create(@RequestBody Course req, @AuthenticationPrincipal LoginUser principal) {
        return courseService.create(req, requireUserId(principal));
    }

    /** 按邀请码加入课程。 */
    @PostMapping("/join")
    public IngestDtos.JoinResult join(@RequestBody IngestDtos.JoinRequest req,
                                      @AuthenticationPrincipal LoginUser principal) {
        Long userId = requireUserId(principal);
        return courseService.join(userId, req == null ? null : req.inviteCode());
    }

    /** 详情（非授课教师自动隐藏邀请码）。 */
    @GetMapping("/{id}")
    public Course detail(@PathVariable("id") Long id,
                         @AuthenticationPrincipal LoginUser principal) {
        return courseService.detail(id, principal == null ? null : principal.getUserId());
    }

    /** 改基本信息（PUT 与 PATCH 同义）。 */
    @PutMapping("/{id}")
    public Course update(@PathVariable("id") Long id, @RequestBody Course req,
                         @AuthenticationPrincipal LoginUser principal) {
        return courseService.update(id, requireUserId(principal), req);
    }

    /** 改基本信息（PATCH 别名）。 */
    @PatchMapping("/{id}")
    public Course patch(@PathVariable("id") Long id, @RequestBody Course req,
                        @AuthenticationPrincipal LoginUser principal) {
        return courseService.update(id, requireUserId(principal), req);
    }

    /** 逻辑删除。 */
    @DeleteMapping("/{id}")
    public java.util.Map<String, Object> delete(@PathVariable("id") Long id,
                                                @AuthenticationPrincipal LoginUser principal) {
        courseService.delete(id, requireUserId(principal));
        return java.util.Map.of("deleted", true, "id", id);
    }

    private Long requireUserId(LoginUser principal) {
        if (principal == null) {
            throw ApiException.unauthorized("未认证：请先登录");
        }
        return principal.getUserId();
    }
}

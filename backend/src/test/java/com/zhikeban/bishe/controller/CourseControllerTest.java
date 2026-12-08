package com.zhikeban.bishe.controller;

import com.zhikeban.bishe.domain.entity.Course;
import com.zhikeban.bishe.security.LoginUser;
import com.zhikeban.bishe.service.CourseService;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.IngestDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * `CourseController` 单测——列表 / 新建（需登录）/ 加入 / 详情 / 改（PUT 与 PATCH 同义）/ 删除。
 * ★ 改删必须把**登录用户**传给服务层（授权在服务层，控制器只负责取主体）。
 */
class CourseControllerTest {

    private CourseService courseService;
    private CourseController controller;
    private final LoginUser principal = new LoginUser(7L, "user-7");

    @BeforeEach
    void setUp() {
        courseService = mock(CourseService.class);
        controller = new CourseController(courseService);
    }

    private static Course course(long id) {
        Course c = new Course();
        c.setId(id);
        c.setName("数据结构");
        return c;
    }

    @Test
    void listAndDetailDelegateWithViewerId() {
        when(courseService.list(5L, 7L)).thenReturn(List.of(course(1L)));
        assertThat(controller.list(5L, principal)).hasSize(1);
        verify(courseService).list(5L, 7L);

        when(courseService.detail(1L, 7L)).thenReturn(course(1L));
        assertThat(controller.detail(1L, principal).getId()).isEqualTo(1L);
        verify(courseService).detail(1L, 7L);
    }

    @Test
    void createRequiresAuthentication() {
        assertThatThrownBy(() -> controller.create(new Course(), null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(401));
    }

    @Test
    void createUsesTheAuthenticatedUserIdAsOperator() {
        Course req = course(0L);
        when(courseService.create(req, 7L)).thenReturn(course(1L));

        assertThat(controller.create(req, principal).getId()).isEqualTo(1L);
        verify(courseService).create(req, 7L);
    }

    @Test
    void joinRequiresAuthenticationAndPassesTheInviteCodeThrough() {
        assertThatThrownBy(() -> controller.join(new IngestDtos.JoinRequest("ABCD2345"), null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(401));

        when(courseService.join(7L, "ABCD2345"))
                .thenReturn(new IngestDtos.JoinResult(3L, "数据库原理", "STUDENT", true));
        IngestDtos.JoinResult result = controller.join(new IngestDtos.JoinRequest("ABCD2345"), principal);

        assertThat(result.courseId()).isEqualTo(3L);
        assertThat(result.joined()).isTrue();
        verify(courseService).join(7L, "ABCD2345");
    }

    @Test
    void putAndPatchBothPassTheAuthenticatedUser() {
        Course req = course(0L);
        when(courseService.update(1L, 7L, req)).thenReturn(course(1L));

        controller.update(1L, req, principal);
        controller.patch(1L, req, principal);

        verify(courseService, org.mockito.Mockito.times(2)).update(1L, 7L, req);
    }

    @Test
    void deletePassesTheAuthenticatedUser() {
        Map<String, Object> body = controller.delete(1L, principal);

        verify(courseService).delete(1L, 7L);
        assertThat(body).containsEntry("deleted", true).containsEntry("id", 1L);
    }

    @Test
    void deleteWithoutPrincipalIs401() {
        assertThatThrownBy(() -> controller.delete(1L, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(401));
        verify(courseService, org.mockito.Mockito.never()).delete(any(), any());
    }
}

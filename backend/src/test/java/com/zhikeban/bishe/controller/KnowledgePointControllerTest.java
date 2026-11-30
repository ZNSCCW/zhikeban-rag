package com.zhikeban.bishe.controller;

import com.zhikeban.bishe.domain.entity.KnowledgePoint;
import com.zhikeban.bishe.security.LoginUser;
import com.zhikeban.bishe.service.KnowledgePointService;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.KnowledgePointDtos.KpCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** `KnowledgePointController` 单测——取主体 + 委派。 */
class KnowledgePointControllerTest {

    private KnowledgePointService service;
    private KnowledgePointController controller;
    private final LoginUser principal = new LoginUser(5L, "user-5");

    @BeforeEach
    void setUp() {
        service = mock(KnowledgePointService.class);
        controller = new KnowledgePointController(service);
    }

    @Test
    void listPassesCourseAndUser() {
        KnowledgePoint kp = new KnowledgePoint();
        kp.setId(1L);
        when(service.list(2L, 5L)).thenReturn(List.of(kp));

        assertThat(controller.list(2L, principal)).hasSize(1);
        verify(service).list(2L, 5L);
    }

    @Test
    void createPassesCourseUserAndBody() {
        KpCommand cmd = new KpCommand("函数依赖", null, null);
        KnowledgePoint kp = new KnowledgePoint();
        kp.setId(3L);
        when(service.create(2L, 5L, cmd)).thenReturn(kp);

        assertThat(controller.create(2L, cmd, principal).getId()).isEqualTo(3L);
    }

    @Test
    void unauthenticatedIs401() {
        assertThatThrownBy(() -> controller.list(2L, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(401));
        assertThatThrownBy(() -> controller.create(2L, new KpCommand("x", null, null), null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(401));
    }
}

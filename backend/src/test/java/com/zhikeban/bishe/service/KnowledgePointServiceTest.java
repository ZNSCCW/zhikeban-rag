package com.zhikeban.bishe.service;

import com.zhikeban.bishe.domain.entity.KnowledgePoint;
import com.zhikeban.bishe.mapper.KnowledgePointMapper;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.KnowledgePointDtos.KpCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * `KnowledgePointService` 单测——错题本的前置数据：成员可读、教师可写、父节点必须同课、同名去重。
 */
class KnowledgePointServiceTest {

    private KnowledgePointMapper mapper;
    private CourseService courseService;
    private KnowledgePointService service;

    @BeforeEach
    void setUp() {
        mapper = mock(KnowledgePointMapper.class);
        courseService = mock(CourseService.class);
        service = new KnowledgePointService(mapper, courseService);
    }

    private static KnowledgePoint kp(long id, long courseId, String name) {
        KnowledgePoint k = new KnowledgePoint();
        k.setId(id);
        k.setCourseId(courseId);
        k.setName(name);
        return k;
    }

    @Test
    void listRequiresMembership() {
        when(mapper.selectList(any())).thenReturn(List.of(kp(1L, 2L, "函数依赖")));

        List<KnowledgePoint> rows = service.list(2L, 7L);

        assertThat(rows).hasSize(1);
        verify(courseService).requireMember(2L, 7L);

        assertThatThrownBy(() -> service.list(null, 7L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void listPropagatesTheMembershipCheck() {
        doThrow(ApiException.forbidden("非课程成员")).when(courseService).requireMember(2L, 9L);

        assertThatThrownBy(() -> service.list(2L, 9L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
    }

    @Test
    void createRequiresTheTeacher() {
        doThrow(ApiException.forbidden("只有授课教师")).when(courseService).requireTeacher(2L, 9L);

        assertThatThrownBy(() -> service.create(2L, 9L, new KpCommand("函数依赖", null, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
        verify(mapper, never()).insert(any(KnowledgePoint.class));
    }

    @Test
    void createValidatesNameAndParent() {
        assertThatThrownBy(() -> service.create(2L, 5L, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.create(2L, 5L, new KpCommand("  ", null, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));

        when(mapper.selectById(99L)).thenReturn(null);
        assertThatThrownBy(() -> service.create(2L, 5L, new KpCommand("函数依赖", 99L, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));

        // 父节点属于别的课程 ⇒ 同样拒绝
        when(mapper.selectById(88L)).thenReturn(kp(88L, 3L, "别课的知识点"));
        assertThatThrownBy(() -> service.create(2L, 5L, new KpCommand("函数依赖", 88L, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void duplicateNameInTheSameCourseIs409() {
        when(mapper.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> service.create(2L, 5L, new KpCommand("函数依赖", null, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(409));
    }

    @Test
    void createInsertsATrimmedRow() {
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.selectById(3L)).thenReturn(kp(3L, 2L, "范式"));

        service.create(2L, 5L, new KpCommand("  函数依赖 ", 3L, "定义"));

        ArgumentCaptor<KnowledgePoint> captor = ArgumentCaptor.forClass(KnowledgePoint.class);
        verify(mapper).insert(captor.capture());
        KnowledgePoint saved = captor.getValue();
        assertThat(saved.getName()).isEqualTo("函数依赖");
        assertThat(saved.getCourseId()).isEqualTo(2L);
        assertThat(saved.getParentId()).isEqualTo(3L);
        assertThat(saved.getDescription()).isEqualTo("定义");
        assertThat(saved.getDeleted()).isZero();
        verify(courseService).requireTeacher(2L, 5L);
    }
}

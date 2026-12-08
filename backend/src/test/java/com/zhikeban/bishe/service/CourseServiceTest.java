package com.zhikeban.bishe.service;

import com.zhikeban.bishe.domain.entity.Course;
import com.zhikeban.bishe.domain.entity.CourseMember;
import com.zhikeban.bishe.mapper.CourseMapper;
import com.zhikeban.bishe.mapper.CourseMemberMapper;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.IngestDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * `CourseService` 单测——CRUD ＋ **成员判定（全系统唯一入口）** ＋ **邀请码加入**，
 * 以及本轮补上的**授权边界**：教师字段不可由客户端指定、改删只有授课教师能做。
 */
class CourseServiceTest {

    private static final String INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T02:00:00Z"), ZONE);

    private CourseMapper courseMapper;
    private CourseMemberMapper courseMemberMapper;
    private CourseService service;

    @BeforeEach
    void setUp() {
        courseMapper = mock(CourseMapper.class);
        courseMemberMapper = mock(CourseMemberMapper.class);
        service = new CourseService(courseMapper, courseMemberMapper, CLOCK);
    }

    private static Course course(long id, long teacherId) {
        Course c = new Course();
        c.setId(id);
        c.setName("数据结构");
        c.setTeacherId(teacherId);
        c.setStatus(1);
        return c;
    }

    @Test
    void listMasksInviteCodeForNonTeachersAndKeepsItForTheTeacher() {
        Course own = course(1L, 5L);
        own.setInviteCode("TEACH123");
        Course other = course(2L, 9L);
        other.setInviteCode("SECRET99");
        when(courseMapper.selectList(any())).thenReturn(List.of(own, other));

        List<Course> asTeacher5 = service.list(null, 5L);
        assertThat(asTeacher5).extracting(Course::getId).containsExactly(1L, 2L);
        assertThat(asTeacher5.get(0).getInviteCode()).isEqualTo("TEACH123");
        assertThat(asTeacher5.get(1).getInviteCode()).isNull();

        own.setInviteCode("TEACH123");
        List<Course> asAnonymous = service.list(5L);
        assertThat(asAnonymous.get(0).getInviteCode()).isNull();
    }

    @Test
    void detailMasksInviteCodeForNonTeachers() {
        Course c = course(1L, 5L);
        c.setInviteCode("ABCD2345");
        when(courseMapper.selectById(1L)).thenReturn(c);

        assertThat(service.detail(1L, 5L).getInviteCode()).isEqualTo("ABCD2345");
        assertThat(service.detail(1L, 8L).getInviteCode()).isNull();
    }

    @Test
    void memberCourseIdsCombinesTaughtAndJoinedCoursesWithoutDuplicates() {
        Course taught = course(1L, 7L);
        CourseMember m1 = new CourseMember();
        m1.setCourseId(1L);
        CourseMember m2 = new CourseMember();
        m2.setCourseId(3L);
        when(courseMapper.selectList(any())).thenReturn(List.of(taught));
        when(courseMemberMapper.selectList(any())).thenReturn(List.of(m1, m2));

        assertThat(service.memberCourseIds(7L)).containsExactly(1L, 3L);
        assertThat(service.memberCourseIds(null)).isEmpty();
    }

    @Test
    void detailThrows404WhenMissing() {
        when(courseMapper.selectById(9L)).thenReturn(null);

        assertThatThrownBy(() -> service.detail(9L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(404));
    }

    @Test
    void createRejectsBlankName() {
        Course req = new Course();
        req.setName("   ");

        assertThatThrownBy(() -> service.create(req, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    /** ★ 回归：客户端传 teacherId / inviteCode / status 一律忽略，教师恒为操作者。 */
    @Test
    void createIgnoresClientSuppliedTeacherInviteCodeAndStatus() {
        Course req = new Course();
        req.setName("  操作系统  ");
        req.setTeacherId(999L);
        req.setInviteCode("HACKED!!");
        req.setStatus(0);

        service.create(req, 7L);

        ArgumentCaptor<Course> captor = ArgumentCaptor.forClass(Course.class);
        verify(courseMapper).insert(captor.capture());
        Course saved = captor.getValue();

        assertThat(saved.getName()).isEqualTo("操作系统");
        assertThat(saved.getTeacherId()).isEqualTo(7L);
        assertThat(saved.getInviteCode()).hasSize(8).isNotEqualTo("HACKED!!");
        assertThat(saved.getInviteCode().chars().allMatch(ch -> INVITE_ALPHABET.indexOf(ch) >= 0)).isTrue();
        assertThat(saved.getSemester()).isEqualTo("未指定学期");
        assertThat(saved.getStatus()).isEqualTo(1);
        assertThat(saved.getDeleted()).isZero();
    }

    @Test
    void updateOnlyTouchesWhitelistedFieldsAndRequiresTheTeacher() {
        when(courseMapper.selectById(1L)).thenReturn(course(1L, 5L));
        Course req = new Course();
        req.setName("新名字");
        req.setTeacherId(999L);
        req.setInviteCode("HACKED");

        Course updated = service.update(1L, 5L, req);

        assertThat(updated.getName()).isEqualTo("新名字");
        assertThat(updated.getTeacherId()).isEqualTo(5L);
        assertThat(updated.getInviteCode()).isNull();
        verify(courseMapper).updateById(updated);
    }

    @Test
    void updateByNonTeacherIsForbidden() {
        when(courseMapper.selectById(1L)).thenReturn(course(1L, 5L));

        assertThatThrownBy(() -> service.update(1L, 9L, new Course()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
        verify(courseMapper, never()).updateById(any(Course.class));
    }

    @Test
    void deleteRequiresTheTeacher() {
        when(courseMapper.selectById(1L)).thenReturn(course(1L, 5L));

        assertThatThrownBy(() -> service.delete(1L, 9L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));

        service.delete(1L, 5L);
        verify(courseMapper).deleteById(1L);
    }

    @Test
    void isMemberReturnsFalseForNullArgumentsWithoutQuerying() {
        assertThat(service.isMember(null, 1L)).isFalse();
        assertThat(service.isMember(1L, null)).isFalse();
    }

    @Test
    void theTeacherIsAlwaysAMemberAndTheOnlyTeacher() {
        when(courseMapper.selectById(1L)).thenReturn(course(1L, 5L));
        when(courseMemberMapper.selectCount(any())).thenReturn(0L);

        assertThat(service.isMember(1L, 5L)).isTrue();
        assertThat(service.isTeacher(1L, 5L)).isTrue();
        assertThat(service.isTeacher(1L, 8L)).isFalse();
    }

    @Test
    void aNonTeacherMemberIsRecognisedByCourseMemberRow() {
        when(courseMapper.selectById(1L)).thenReturn(course(1L, 5L));
        when(courseMemberMapper.selectCount(any())).thenReturn(1L);

        assertThat(service.isMember(1L, 8L)).isTrue();
        assertThat(service.isTeacher(1L, 8L)).isFalse();
    }

    @Test
    void requireMemberThrows403ForOutsiders() {
        when(courseMapper.selectById(1L)).thenReturn(course(1L, 5L));
        when(courseMemberMapper.selectCount(any())).thenReturn(0L);

        assertThatThrownBy(() -> service.requireMember(1L, 8L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));

        service.requireMember(1L, 5L);
    }

    @Test
    void joinRejectsUnknownInviteCodeWith404() {
        when(courseMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.join(8L, "NOPE1234"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(404));
        verify(courseMemberMapper, never()).insert(any(CourseMember.class));
    }

    @Test
    void joinRejectsBlankInviteCodeWith400() {
        assertThatThrownBy(() -> service.join(8L, "  "))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void joinRejectsExpiredInviteCode() {
        Course c = course(1L, 5L);
        c.setInviteExpireAt(LocalDateTime.of(2020, 1, 1, 0, 0));
        when(courseMapper.selectOne(any())).thenReturn(c);

        assertThatThrownBy(() -> service.join(8L, "ABCD2345"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
    }

    @Test
    void joinRejectsDisabledCourse() {
        Course c = course(1L, 5L);
        c.setStatus(0);
        when(courseMapper.selectOne(any())).thenReturn(c);

        assertThatThrownBy(() -> service.join(8L, "ABCD2345"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
    }

    @Test
    void joinInsertsAMemberRowForANewStudent() {
        when(courseMapper.selectOne(any())).thenReturn(course(1L, 5L));
        when(courseMapper.selectById(1L)).thenReturn(course(1L, 5L));
        when(courseMemberMapper.selectCount(any())).thenReturn(0L);

        IngestDtos.JoinResult result = service.join(8L, " abcd2345 ");

        assertThat(result.joined()).isTrue();
        assertThat(result.courseId()).isEqualTo(1L);
        assertThat(result.role()).isEqualTo("STUDENT");

        ArgumentCaptor<CourseMember> captor = ArgumentCaptor.forClass(CourseMember.class);
        verify(courseMemberMapper).insert(captor.capture());
        CourseMember saved = captor.getValue();
        assertThat(saved.getCourseId()).isEqualTo(1L);
        assertThat(saved.getUserId()).isEqualTo(8L);
        assertThat(saved.getRoleInCourse()).isEqualTo("STUDENT");
        assertThat(saved.getDeleted()).isZero();
    }

    @Test
    void joinIsIdempotentForExistingMembersAndTheTeacher() {
        when(courseMapper.selectOne(any())).thenReturn(course(1L, 5L));
        when(courseMapper.selectById(1L)).thenReturn(course(1L, 5L));
        when(courseMemberMapper.selectCount(any())).thenReturn(1L);

        IngestDtos.JoinResult member = service.join(8L, "ABCD2345");
        IngestDtos.JoinResult teacher = service.join(5L, "ABCD2345");

        assertThat(member.joined()).isFalse();
        assertThat(member.role()).isEqualTo("STUDENT");
        assertThat(teacher.joined()).isFalse();
        assertThat(teacher.role()).isEqualTo("TEACHER");
        verify(courseMemberMapper, never()).insert(any(CourseMember.class));
    }
}

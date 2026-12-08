package com.zhikeban.bishe.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zhikeban.bishe.domain.entity.Course;
import com.zhikeban.bishe.domain.entity.CourseMember;
import com.zhikeban.bishe.mapper.CourseMapper;
import com.zhikeban.bishe.mapper.CourseMemberMapper;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.IngestDtos;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 课程服务：列表 / 新建 / 详情 / 改 / 删 / **成员判定** / **按邀请码加入**。
 *
 * <p>★★ 授权口径（本轮的修复重点）：
 * <ul>
 *   <li>{@link #create} **不信任**请求体里的 {@code teacherId}/{@code inviteCode}/{@code status}——
 *       授课教师恒为操作者本人，邀请码服务端生成。否则任何登录用户都能把课程挂到别人名下、
 *       或把自己指定为某课的教师。</li>
 *   <li>{@link #update}/{@link #delete} 只有**授课教师**可做（{@link #requireTeacher}）。</li>
 *   <li>{@link #isMember} 仍是全系统唯一的成员判定入口（RAG 权限过滤、错题、统计都复用它）。</li>
 * </ul>
 *
 * <p>★ 没有"加入课程"入口时，{@code course_member} 永远不会有行 ⇒ 非教师用户永远查不到资料，
 * 权限模型等于不可用。所以本轮补上 {@link #join}（邀请码 → 写成员行）。
 */
@Service
public class CourseService {

    private static final String INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private final SecureRandom random = new SecureRandom();

    private final CourseMapper courseMapper;
    private final CourseMemberMapper courseMemberMapper;
    private final Clock clock;

    public CourseService(CourseMapper courseMapper, CourseMemberMapper courseMemberMapper, Clock clock) {
        this.courseMapper = courseMapper;
        this.courseMemberMapper = courseMemberMapper;
        this.clock = clock;
    }

    /** 列表（默认脱敏邀请码；对外请优先传当前登录用户调用 {@link #list(Long, Long)}）。 */
    public List<Course> list(Long teacherId) {
        return list(teacherId, null);
    }

    /**
     * 列表（可按教师过滤；不传则全部）。
     *
     * <p>★ 邀请码脱敏：只有该课程的授课教师本人可见 {@code inviteCode}，
     * 学生或未登录视角一律置空，防止任意用户通过课程列表直接拿到邀请码越权入课。</p>
     */
    public List<Course> list(Long teacherId, Long viewerId) {
        List<Course> rows = courseMapper.selectList(Wrappers.<Course>lambdaQuery()
                .eq(teacherId != null, Course::getTeacherId, teacherId)
                .orderByDesc(Course::getId));
        for (Course c : rows) {
            maskInviteCodeIfNotTeacher(c, viewerId);
        }
        return rows;
    }

    /** 详情（内部读取，不做邀请码脱敏）。 */
    public Course detail(Long id) {
        Course c = courseMapper.selectById(id);
        if (c == null) {
            throw ApiException.notFound("课程不存在：" + id);
        }
        return c;
    }

    /** 详情（对外视角：非授课教师隐藏 {@code inviteCode}）。 */
    public Course detail(Long id, Long viewerId) {
        Course c = detail(id);
        return maskInviteCodeIfNotTeacher(c, viewerId);
    }

    /**
     * 新建课程。授课教师 = 操作者；邀请码服务端生成；状态默认启用。
     *
     * <p>★ 只接受 {@code name / semester / credit / cover} 四个字段，其余一律忽略。
     */
    public Course create(Course req, Long operatorId) {
        if (req.getName() == null || req.getName().isBlank()) {
            throw ApiException.badRequest("课程名称不能为空");
        }
        Course c = new Course();
        c.setName(req.getName().strip());
        c.setTeacherId(operatorId);
        c.setSemester(req.getSemester() == null || req.getSemester().isBlank() ? "未指定学期" : req.getSemester());
        c.setCredit(req.getCredit());
        c.setCover(req.getCover());
        c.setInviteCode(newInviteCode());
        c.setStatus(1);
        c.setDeleted(0);
        courseMapper.insert(c);
        return c;
    }

    /** 改基本信息（仅授课教师；只允许改四个白名单字段）。 */
    public Course update(Long id, Long userId, Course req) {
        Course c = detail(id);
        requireTeacher(c, userId, "只有授课教师可以修改课程信息");
        if (req.getName() != null && !req.getName().isBlank()) {
            c.setName(req.getName());
        }
        if (req.getSemester() != null && !req.getSemester().isBlank()) {
            c.setSemester(req.getSemester());
        }
        if (req.getCredit() != null) {
            c.setCredit(req.getCredit());
        }
        if (req.getCover() != null) {
            c.setCover(req.getCover());
        }
        courseMapper.updateById(c);
        return c;
    }

    /** 逻辑删除（仅授课教师）。 */
    public void delete(Long id, Long userId) {
        Course c = detail(id);
        requireTeacher(c, userId, "只有授课教师可以删除课程");
        courseMapper.deleteById(id);
    }

    /**
     * **成员判定（全系统唯一入口）** —— 授课教师天然是成员；其余人查 {@code course_member}。
     *
     * @param courseId 课程标识
     * @param userId   用户标识
     * @return 是（教师或未退课的成员）则真；参数缺失 / 课程不存在一律"不确认"
     */
    public boolean isMember(Long courseId, Long userId) {
        if (courseId == null || userId == null) {
            return false;
        }
        Course course = courseMapper.selectById(courseId);
        if (course != null && userId.equals(course.getTeacherId())) {
            return true;
        }
        Long n = courseMemberMapper.selectCount(Wrappers.<CourseMember>lambdaQuery()
                .eq(CourseMember::getCourseId, courseId)
                .eq(CourseMember::getUserId, userId));
        return n != null && n > 0;
    }

    /** 返回当前用户有权访问的全部课程 ID（授课教师 + 已加入成员，去重）。 */
    public List<Long> memberCourseIds(Long userId) {
        if (userId == null) {
            return List.of();
        }
        Set<Long> ids = new LinkedHashSet<>();
        List<Course> taught = courseMapper.selectList(Wrappers.<Course>lambdaQuery()
                .eq(Course::getTeacherId, userId));
        if (taught != null) {
            for (Course c : taught) {
                if (c != null && c.getId() != null) {
                    ids.add(c.getId());
                }
            }
        }
        List<CourseMember> joined = courseMemberMapper.selectList(Wrappers.<CourseMember>lambdaQuery()
                .eq(CourseMember::getUserId, userId));
        if (joined != null) {
            for (CourseMember m : joined) {
                if (m != null && m.getCourseId() != null) {
                    ids.add(m.getCourseId());
                }
            }
        }
        return List.copyOf(ids);
    }

    /** 是否授课教师（不存在的课程一律假）。 */
    public boolean isTeacher(Long courseId, Long userId) {
        if (courseId == null || userId == null) {
            return false;
        }
        Course course = courseMapper.selectById(courseId);
        return course != null && userId.equals(course.getTeacherId());
    }

    /**
     * 断言"是课程成员"，否则 403。用于资料读取与 RAG 问答的**入口**校验
     * （链路里还有 {@code PermissionFilter} 二次过滤，两层都要有）。
     */
    public void requireMember(Long courseId, Long userId) {
        if (!isMember(courseId, userId)) {
            throw ApiException.forbidden("非课程成员，无权访问该课程资料（40301）");
        }
    }

    /** 断言"是授课教师"，否则 403。 */
    public void requireTeacher(Long courseId, Long userId) {
        Course c = detail(courseId);
        requireTeacher(c, userId, "只有授课教师可以执行该操作");
    }

    private void requireTeacher(Course c, Long userId, String message) {
        if (userId == null || !userId.equals(c.getTeacherId())) {
            throw ApiException.forbidden(message);
        }
    }

    /**
     * 按邀请码加入课程。
     *
     * <p>★ 幂等：已经是成员（含教师本人）时返回 {@code joined = false}，不重复插行。
     *
     * @param userId     当前登录用户（取自令牌，不接受请求体传入）
     * @param inviteCode 邀请码（大小写不敏感）
     * @return 课程摘要 + 是否本次新加入
     */
    public IngestDtos.JoinResult join(Long userId, String inviteCode) {
        String code = inviteCode == null ? "" : inviteCode.strip().toUpperCase(Locale.ROOT);
        if (code.isEmpty()) {
            throw ApiException.badRequest("邀请码不能为空");
        }
        Course course = courseMapper.selectOne(Wrappers.<Course>lambdaQuery()
                .eq(Course::getInviteCode, code)
                .last("LIMIT 1"));
        if (course == null) {
            throw ApiException.notFound("邀请码无效：" + code);
        }
        if (course.getStatus() != null && course.getStatus() == 0) {
            throw ApiException.forbidden("课程已停用，无法加入：" + course.getName());
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (course.getInviteExpireAt() != null && course.getInviteExpireAt().isBefore(now)) {
            throw ApiException.forbidden("邀请码已过期，请联系授课教师");
        }
        if (userId.equals(course.getTeacherId())) {
            return new IngestDtos.JoinResult(course.getId(), course.getName(), "TEACHER", false);
        }
        if (isMember(course.getId(), userId)) {
            return new IngestDtos.JoinResult(course.getId(), course.getName(), "STUDENT", false);
        }
        CourseMember member = new CourseMember();
        member.setCourseId(course.getId());
        member.setUserId(userId);
        member.setRoleInCourse("STUDENT");
        member.setJoinedAt(now);
        member.setCreatedAt(now);
        member.setUpdatedAt(now);
        member.setDeleted(0);
        courseMemberMapper.insert(member);
        return new IngestDtos.JoinResult(course.getId(), course.getName(), "STUDENT", true);
    }

    private Course maskInviteCodeIfNotTeacher(Course c, Long viewerId) {
        if (c != null && (viewerId == null || !viewerId.equals(c.getTeacherId()))) {
            c.setInviteCode(null);
        }
        return c;
    }

    private String newInviteCode() {
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            sb.append(INVITE_ALPHABET.charAt(random.nextInt(INVITE_ALPHABET.length())));
        }
        return sb.toString();
    }
}

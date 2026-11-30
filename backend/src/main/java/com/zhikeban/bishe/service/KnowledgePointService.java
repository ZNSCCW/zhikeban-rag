package com.zhikeban.bishe.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zhikeban.bishe.domain.entity.KnowledgePoint;
import com.zhikeban.bishe.mapper.KnowledgePointMapper;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.KnowledgePointDtos.KpCommand;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 知识点服务——错题本与学情统计的**前置数据**。
 *
 * <p>★ 权限：读 = 课程成员；写 = 授课教师（学生不能改课程的知识点体系）。
 *
 * <p>★ 为什么要这个类：错题入库要求 `kpIds` 非空，而此前系统里**没有任何创建/查询知识点的端点**，
 * 也没有对应实体 —— 功能在接口层面不可达。这里把它补齐。
 */
@Service
public class KnowledgePointService {

    private static final int NAME_MAX = 64;

    private final KnowledgePointMapper knowledgePointMapper;
    private final CourseService courseService;

    public KnowledgePointService(KnowledgePointMapper knowledgePointMapper, CourseService courseService) {
        this.knowledgePointMapper = knowledgePointMapper;
        this.courseService = courseService;
    }

    /** 某门课的全部知识点（成员可读，按 id 升序）。 */
    public List<KnowledgePoint> list(Long courseId, Long userId) {
        if (courseId == null) {
            throw ApiException.badRequest("courseId 不能为空");
        }
        courseService.requireMember(courseId, userId);
        return knowledgePointMapper.selectList(Wrappers.<KnowledgePoint>lambdaQuery()
                .eq(KnowledgePoint::getCourseId, courseId)
                .orderByAsc(KnowledgePoint::getId));
    }

    /** 新建知识点（仅授课教师）。 */
    public KnowledgePoint create(Long courseId, Long userId, KpCommand cmd) {
        if (courseId == null) {
            throw ApiException.badRequest("courseId 不能为空");
        }
        courseService.requireTeacher(courseId, userId);
        if (cmd == null || cmd.name() == null || cmd.name().isBlank()) {
            throw ApiException.badRequest("知识点名称不能为空");
        }
        String name = cmd.name().strip();
        if (name.length() > NAME_MAX) {
            throw ApiException.badRequest("知识点名称最长 " + NAME_MAX + " 个字符");
        }
        if (cmd.parentId() != null) {
            KnowledgePoint parent = knowledgePointMapper.selectById(cmd.parentId());
            if (parent == null || !courseId.equals(parent.getCourseId())) {
                throw ApiException.badRequest("父知识点不存在或不属于该课程：" + cmd.parentId());
            }
        }
        Long dup = knowledgePointMapper.selectCount(Wrappers.<KnowledgePoint>lambdaQuery()
                .eq(KnowledgePoint::getCourseId, courseId)
                .eq(KnowledgePoint::getName, name));
        if (dup != null && dup > 0) {
            throw ApiException.conflict("该课程下已存在同名知识点：" + name);
        }

        LocalDateTime now = LocalDateTime.now();
        KnowledgePoint kp = new KnowledgePoint();
        kp.setCourseId(courseId);
        kp.setParentId(cmd.parentId());
        kp.setName(name);
        kp.setDescription(cmd.description());
        kp.setCreatedAt(now);
        kp.setUpdatedAt(now);
        kp.setDeleted(0);
        knowledgePointMapper.insert(kp);
        return kp;
    }
}

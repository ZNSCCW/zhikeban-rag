package com.zhikeban.bishe.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zhikeban.bishe.domain.entity.Material;
import com.zhikeban.bishe.mapper.MaterialMapper;
import com.zhikeban.bishe.web.ApiException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 课程资料服务：元数据 CRUD ＋ 成员级可见性。
 *
 * <p>★★ 授权口径（本轮的修复重点）：
 * <ul>
 *   <li>读（列表 / 详情 / 切片）：必须是该课程成员（{@link CourseService#requireMember}）；</li>
 *   <li>写（改 / 删）：必须是**授课教师或资料上传者**；</li>
 *   <li>{@code uploader_id} 恒取登录用户，**不接受请求体传入**（否则可以冒充别人上传）。</li>
 * </ul>
 *
 * <p>★ {@code storage_path} 是内部存储键，出参前一律置空。
 * <p>★ 文本入库（切片 / 向量）在 {@link IngestService}；本类只管元数据与可见性。
 */
@Service
public class MaterialService {

    private final MaterialMapper materialMapper;
    private final CourseService courseService;
    private final IngestService ingestService;

    public MaterialService(MaterialMapper materialMapper, CourseService courseService,
                           IngestService ingestService) {
        this.materialMapper = materialMapper;
        this.courseService = courseService;
        this.ingestService = ingestService;
    }

    /** 列表（**必须**指定课程，且只能是成员）。 */
    public List<Material> list(Long courseId, Long userId) {
        if (courseId == null) {
            throw ApiException.badRequest("courseId 不能为空（资料列表按课程查询）");
        }
        courseService.requireMember(courseId, userId);
        List<Material> rows = materialMapper.selectList(Wrappers.<Material>lambdaQuery()
                .eq(Material::getCourseId, courseId)
                .orderByDesc(Material::getId));
        Map<Long, Integer> counts = ingestService.chunkCounts(rows.stream().map(Material::getId).toList());
        for (Material m : rows) {
            m.setChunkCount(counts.getOrDefault(m.getId(), 0));
            hideStoragePath(m);
        }
        return rows;
    }

    /** 详情（仅成员）。 */
    public Material detail(Long id, Long userId) {
        Material m = load(id);
        courseService.requireMember(m.getCourseId(), userId);
        m.setChunkCount(ingestService.chunkCounts(List.of(id)).getOrDefault(id, 0));
        return hideStoragePath(m);
    }

    /** 新建（成员可上传；上传者 = 登录用户）。 */
    public Material create(Material req, Long userId) {
        if (req.getCourseId() == null) {
            throw ApiException.badRequest("courseId 不能为空");
        }
        courseService.requireMember(req.getCourseId(), userId);
        if (req.getName() == null || req.getName().isBlank()) {
            throw ApiException.badRequest("资料名称不能为空");
        }
        Material m = new Material();
        m.setCourseId(req.getCourseId());
        m.setName(req.getName().strip());
        m.setType(req.getType() == null || req.getType().isBlank() ? "TEXT" : req.getType());
        m.setSize(req.getSize() == null ? 0L : Math.max(0L, req.getSize()));
        m.setStoragePath("local://material/" + System.currentTimeMillis());
        m.setChapter(req.getChapter());
        m.setTags(req.getTags());
        m.setUploaderId(userId);
        m.setParseStatus(0);
        m.setDownloadCount(0);
        m.setDeleted(0);
        materialMapper.insert(m);
        return hideStoragePath(m);
    }

    /** 改元数据（教师或上传者；白名单：名称 / 类型 / 章节 / 标签 / 大小）。 */
    public Material update(Long id, Long userId, Material req) {
        Material m = load(id);
        requireWritable(m, userId, "只有授课教师或资料上传者可以修改资料");
        if (req.getName() != null && !req.getName().isBlank()) {
            m.setName(req.getName().strip());
        }
        if (req.getType() != null && !req.getType().isBlank()) {
            m.setType(req.getType());
        }
        if (req.getChapter() != null) {
            m.setChapter(req.getChapter());
        }
        if (req.getTags() != null) {
            m.setTags(req.getTags());
        }
        if (req.getSize() != null) {
            m.setSize(Math.max(0L, req.getSize()));
        }
        materialMapper.updateById(m);
        return hideStoragePath(m);
    }

    /** 逻辑删除（教师或上传者）；同时清掉切片与向量，避免孤儿数据被检索到。 */
    public void delete(Long id, Long userId) {
        Material m = load(id);
        requireWritable(m, userId, "只有授课教师或资料上传者可以删除资料");
        ingestService.purge(id);
        materialMapper.deleteById(id);
    }

    /** 内部读取（不做可见性判断，调用方自己补）。 */
    private Material load(Long id) {
        Material m = materialMapper.selectById(id);
        if (m == null) {
            throw ApiException.notFound("资料不存在：" + id);
        }
        return m;
    }

    private void requireWritable(Material m, Long userId, String message) {
        boolean uploader = userId != null && userId.equals(m.getUploaderId());
        if (!uploader && !courseService.isTeacher(m.getCourseId(), userId)) {
            throw ApiException.forbidden(message);
        }
    }

    private Material hideStoragePath(Material m) {
        m.setStoragePath(null);
        return m;
    }
}

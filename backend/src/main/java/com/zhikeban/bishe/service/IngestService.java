package com.zhikeban.bishe.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhikeban.bishe.domain.entity.Material;
import com.zhikeban.bishe.domain.entity.MaterialChunk;
import com.zhikeban.bishe.mapper.MaterialChunkMapper;
import com.zhikeban.bishe.mapper.MaterialMapper;
import com.zhikeban.bishe.vector.EmbeddingClient;
import com.zhikeban.bishe.vector.VectorRecord;
import com.zhikeban.bishe.vector.VectorStore;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.IngestDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **资料入库**：纯文本 → 切片 → 嵌入 → 写向量（+ 更新解析状态）。
 *
 * <p>★ 这是本轮补上的"链路前半段"。此前仓库里只有"检索/生成"半边，切片表永远是空的。
 *
 * <p>★ 幂等重建：每次入库先**物理删除**旧切片并清掉它们的向量，再整批写入
 * （自然键 `(material_id, chunk_index)` 由本类维护，不依赖库上的唯一索引）。
 *
 * <p>★ 不做二进制解析：PDF/PPT 抽文本需要额外依赖与 OCR 兜底，本仓库明确不做——
 * 文本由调用方抽取后传入。这条边界写进 README，不用"支持 PDF"糊过去。
 *
 * <p>★ 嵌入失败**不静默**：{@link EmbeddingClient} 默认不允许哈希兜底，Ollama 不可用时会抛
 * 503 并说明原因；此时切片已写、向量未写，重新入库即可全文覆盖。
 */
@Service
public class IngestService {

    private static final Logger log = LoggerFactory.getLogger(IngestService.class);

    /** 切片预览截断长度。 */
    private static final int PREVIEW_CHARS = 80;

    private final MaterialMapper materialMapper;
    private final MaterialChunkMapper chunkMapper;
    private final VectorStore vectorStore;
    private final EmbeddingClient embeddingClient;
    private final CourseService courseService;
    private final ObjectMapper objectMapper;
    private final int chunkSize;
    private final int chunkOverlap;
    private final int maxChars;
    private final int maxChunks;

    public IngestService(MaterialMapper materialMapper,
                         MaterialChunkMapper chunkMapper,
                         VectorStore vectorStore,
                         EmbeddingClient embeddingClient,
                         CourseService courseService,
                         ObjectMapper objectMapper,
                         @Value("${zhikeban.ingest.chunk-size:500}") int chunkSize,
                         @Value("${zhikeban.ingest.chunk-overlap:64}") int chunkOverlap,
                         @Value("${zhikeban.ingest.max-chars:200000}") int maxChars,
                         @Value("${zhikeban.ingest.max-chunks:400}") int maxChunks) {
        this.materialMapper = materialMapper;
        this.chunkMapper = chunkMapper;
        this.vectorStore = vectorStore;
        this.embeddingClient = embeddingClient;
        this.courseService = courseService;
        this.objectMapper = objectMapper;
        this.chunkSize = chunkSize;
        this.chunkOverlap = chunkOverlap;
        this.maxChars = maxChars;
        this.maxChunks = maxChunks;
    }

    /**
     * 入库（覆盖式）。
     *
     * @param materialId 资料标识
     * @param userId     操作者（必须是课程教师或资料上传者）
     * @param req        文本 + 可选章节
     * @return 切片数 / 向量数 / 维度 / 正文字数
     */
    public IngestDtos.IngestResult ingest(Long materialId, Long userId, IngestDtos.IngestRequest req) {
        Material material = load(materialId);
        requireWritable(material, userId);
        if (req == null || req.text() == null || req.text().isBlank()) {
            throw ApiException.badRequest("入库文本不能为空");
        }
        String text = req.text().strip();
        if (text.length() > maxChars) {
            throw ApiException.badRequest("文本过长：" + text.length() + " 字符，上限 " + maxChars);
        }
        List<String> pieces = Chunker.split(text, chunkSize, chunkOverlap);
        if (pieces.isEmpty()) {
            throw ApiException.badRequest("切片结果为空：请检查文本内容");
        }
        if (pieces.size() > maxChunks) {
            throw ApiException.badRequest("切片数 " + pieces.size() + " 超过单次入库上限 " + maxChunks
                    + "，请拆分资料后分批入库");
        }

        /* ① 先嵌入（不占数据库连接；失败则这一步就停，库里不会留下半截数据） */
        List<float[]> vectors = new ArrayList<>(pieces.size());
        int dim = 0;
        for (String piece : pieces) {
            float[] v;
            try {
                v = embeddingClient.embed(piece);
            } catch (RuntimeException e) {
                throw new ApiException(503, "嵌入服务不可用，未写入任何切片：" + e.getMessage());
            }
            if (v == null || v.length == 0) {
                throw new ApiException(503, "嵌入服务返回空向量，未写入任何切片");
            }
            if (dim == 0) {
                dim = v.length;
            } else if (v.length != dim) {
                throw new ApiException(500, "同一次入库出现不同维度：" + dim + " / " + v.length);
            }
            vectors.add(v);
        }

        /* ② 覆盖旧切片与旧向量 */
        purgeVectors(materialId);

        String chapter = req.chapter() == null || req.chapter().isBlank()
                ? material.getChapter() : req.chapter().strip();

        /* ③ 写切片 */
        LocalDateTime now = LocalDateTime.now();
        List<Long> chunkIds = new ArrayList<>(pieces.size());
        for (int i = 0; i < pieces.size(); i++) {
            MaterialChunk chunk = new MaterialChunk();
            chunk.setMaterialId(materialId);
            chunk.setChunkIndex(i);
            chunk.setContent(pieces.get(i));
            chunk.setChapter(chapter);
            chunk.setCreatedAt(now);
            chunk.setUpdatedAt(now);
            chunk.setDeleted(0);
            chunkMapper.insert(chunk);
            chunkIds.add(chunk.getId());
        }

        /* ④ 写向量 */
        List<VectorRecord> records = new ArrayList<>(pieces.size());
        for (int i = 0; i < pieces.size(); i++) {
            records.add(new VectorRecord(chunkIds.get(i), material.getCourseId(), dim, vectors.get(i),
                    metadata(material.getName(), chapter, i + 1)));
        }
        int written;
        try {
            written = vectorStore.upsert(records);
        } catch (RuntimeException e) {
            markParseStatus(material, 2);
            throw new ApiException(503, "切片已写入，但向量化失败（重新入库即可覆盖）：" + e.getMessage());
        }

        material.setParseStatus(1);
        // ★ size 是"字节数"（列注释如此），不是字符数：中文按 UTF-8 算会翻三倍
        material.setSize((long) text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        if (chapter != null && !chapter.isBlank()) {
            material.setChapter(chapter);
        }
        materialMapper.updateById(material);
        log.info("资料入库完成：material={} 切片={} 向量={} 维度={} 文本={}字符",
                materialId, pieces.size(), written, dim, text.length());
        return new IngestDtos.IngestResult(materialId, pieces.size(), written, dim, text.length(), 1);
    }

    /**
     * 切片列表（成员可读）。
     *
     * @param materialId 资料标识
     * @param userId     当前用户（必须是课程成员）
     */
    public IngestDtos.ChunkList chunks(Long materialId, Long userId) {
        Material material = load(materialId);
        courseService.requireMember(material.getCourseId(), userId);
        List<MaterialChunk> rows = chunkMapper.selectList(Wrappers.<MaterialChunk>lambdaQuery()
                .eq(MaterialChunk::getMaterialId, materialId)
                .orderByAsc(MaterialChunk::getChunkIndex));
        List<IngestDtos.ChunkPreview> previews = new ArrayList<>(rows.size());
        for (MaterialChunk c : rows) {
            previews.add(new IngestDtos.ChunkPreview(c.getId(), c.getChunkIndex(), c.getChapter(),
                    c.getPageNo(), preview(c.getContent())));
        }
        return new IngestDtos.ChunkList(materialId, previews.size(), previews);
    }

    /**
     * 清掉某资料的全部切片与向量（资料删除 / 重新入库前调用）。
     *
     * @return 被清掉的切片数
     */
    public int purge(Long materialId) {
        List<Long> ids = chunkMapper.selectIdsByMaterialId(materialId);
        if (ids != null && !ids.isEmpty()) {
            try {
                vectorStore.delete(ids);
            } catch (RuntimeException e) {
                // ★ 向量清不掉不能让数据删除失败：记日志，切片照删，残留向量由下次重建覆盖
                log.warn("清理资料 {} 的向量失败（继续删除切片）：{}", materialId, e.getMessage());
            }
        }
        int deleted = chunkMapper.deleteByMaterialId(materialId);
        if (deleted > 0) {
            log.info("资料 {} 清理切片 {} 条（含向量）", materialId, deleted);
        }
        return deleted;
    }

    /**
     * 批量取"每篇资料已入库的切片数"（一次分组查询，避免列表页 N+1）。
     *
     * @param materialIds 资料 id 列表
     * @return 资料 id → 切片数（没有切片的资料不出现在 map 里）
     */
    public Map<Long, Integer> chunkCounts(List<Long> materialIds) {
        if (materialIds == null || materialIds.isEmpty()) {
            return Map.of();
        }
        List<Map<String, Object>> rows = chunkMapper.selectMaps(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<MaterialChunk>()
                        .select("material_id AS materialId", "COUNT(*) AS cnt")
                        .in("material_id", materialIds)
                        .eq("deleted", 0)
                        .groupBy("material_id"));
        Map<Long, Integer> out = new java.util.HashMap<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("materialId");
            Object cnt = row.get("cnt");
            if (id instanceof Number n && cnt instanceof Number c) {
                out.put(n.longValue(), c.intValue());
            }
        }
        return out;
    }

    /** 清向量（保留切片，供"重新切片前"使用）。 */
    private void purgeVectors(Long materialId) {
        List<Long> ids = chunkMapper.selectIdsByMaterialId(materialId);
        if (ids != null && !ids.isEmpty()) {
            try {
                vectorStore.delete(ids);
            } catch (RuntimeException e) {
                log.warn("清理旧向量失败（继续覆盖切片）：{}", e.getMessage());
            }
            chunkMapper.deleteByMaterialId(materialId);
        }
    }

    private Material load(Long materialId) {
        if (materialId == null) {
            throw ApiException.badRequest("materialId 不能为空");
        }
        Material m = materialMapper.selectById(materialId);
        if (m == null) {
            throw ApiException.notFound("资料不存在：" + materialId);
        }
        return m;
    }

    /**
     * 写权限预检（文件上传解析前调用，防止未授权用户借 PDF/Office 解析消耗 CPU 与内存）。
     *
     * @param materialId 资料标识
     * @param userId     操作者（必须是授课教师或资料上传者）
     */
    public void requireWritable(Long materialId, Long userId) {
        requireWritable(load(materialId), userId);
    }

    /** 写权限：课程教师或资料上传者。 */
    private void requireWritable(Material material, Long userId) {
        boolean uploader = userId != null && userId.equals(material.getUploaderId());
        if (!uploader && !courseService.isTeacher(material.getCourseId(), userId)) {
            throw ApiException.forbidden("只有授课教师或资料上传者可以导入资料内容");
        }
    }

    private void markParseStatus(Material material, int status) {
        try {
            material.setParseStatus(status);
            materialMapper.updateById(material);
        } catch (RuntimeException e) {
            log.warn("回写 parse_status 失败：{}", e.getMessage());
        }
    }

    /** 向量元数据（JSON 文本，检索时回填资料名/章节/页码）。 */
    private String metadata(String materialName, String chapter, int pageNo) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("materialName", materialName);
        if (chapter != null && !chapter.isBlank()) {
            meta.put("chapter", chapter);
        }
        meta.put("pageNo", pageNo);
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return "{}";
        }
    }

    private static String preview(String content) {
        if (content == null) {
            return "";
        }
        String s = content.strip();
        return s.length() <= PREVIEW_CHARS ? s : s.substring(0, PREVIEW_CHARS) + "…";
    }
}

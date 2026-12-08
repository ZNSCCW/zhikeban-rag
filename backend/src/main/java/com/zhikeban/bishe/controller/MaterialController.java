package com.zhikeban.bishe.controller;

import com.zhikeban.bishe.domain.entity.Material;
import com.zhikeban.bishe.security.LoginUser;
import com.zhikeban.bishe.service.DocumentTextExtractor;
import com.zhikeban.bishe.service.IngestService;
import com.zhikeban.bishe.service.MaterialService;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.IngestDtos;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 课程资料端点。
 *
 * <table>
 *   <caption>端点</caption>
 *   <tr><td>{@code GET  /api/materials?courseId=}</td><td>列表（仅课程成员）</td></tr>
 *   <tr><td>{@code POST /api/materials}</td><td>新建元数据（上传者 = 登录用户）</td></tr>
 *   <tr><td>{@code GET  /api/materials/{id}}</td><td>详情（仅课程成员）</td></tr>
 *   <tr><td>{@code PUT  /api/materials/{id}}</td><td>改元数据（教师或上传者）</td></tr>
 *   <tr><td>{@code DELETE /api/materials/{id}}</td><td>逻辑删除（教师或上传者，连带清切片与向量）</td></tr>
 * </table>
 *
 * <p>★★ 入库（本轮补全）：
 * <table>
 *   <caption>入库端点</caption>
 *   <tr><td>{@code POST /api/materials/{id}/ingest}</td><td>纯文本 → 切片 → 嵌入 → 向量</td></tr>
 *   <tr><td>{@code GET  /api/materials/{id}/chunks}</td><td>切片列表与预览（仅课程成员）</td></tr>
 * </table>
 *
 * <p>★ 不做二进制解析：PDF/PPT 需先由调用方抽出文本，再走 {@code /ingest}。
 */
@RestController
@RequestMapping("/api/materials")
public class MaterialController {

    private final MaterialService materialService;
    private final IngestService ingestService;
    private final DocumentTextExtractor extractor;

    public MaterialController(MaterialService materialService, IngestService ingestService,
                              DocumentTextExtractor extractor) {
        this.materialService = materialService;
        this.ingestService = ingestService;
        this.extractor = extractor;
    }

    /** 列表（必须带 courseId）。 */
    @GetMapping
    public List<Material> list(@RequestParam("courseId") Long courseId,
                               @AuthenticationPrincipal LoginUser principal) {
        return materialService.list(courseId, requireUserId(principal));
    }

    /** 新建（元数据登记）。 */
    @PostMapping
    public Material create(@RequestBody Material req, @AuthenticationPrincipal LoginUser principal) {
        return materialService.create(req, requireUserId(principal));
    }

    /** 详情。 */
    @GetMapping("/{id}")
    public Material detail(@PathVariable("id") Long id,
                           @AuthenticationPrincipal LoginUser principal) {
        return materialService.detail(id, requireUserId(principal));
    }

    /** 改元数据。 */
    @PutMapping("/{id}")
    public Material update(@PathVariable("id") Long id, @RequestBody Material req,
                           @AuthenticationPrincipal LoginUser principal) {
        return materialService.update(id, requireUserId(principal), req);
    }

    /** 逻辑删除（连带清切片与向量）。 */
    @DeleteMapping("/{id}")
    public java.util.Map<String, Object> delete(@PathVariable("id") Long id,
                                                @AuthenticationPrincipal LoginUser principal) {
        materialService.delete(id, requireUserId(principal));
        return java.util.Map.of("deleted", true, "id", id);
    }

    /** 入库：纯文本 → 切片 → 嵌入 → 向量。 */
    @PostMapping("/{id}/ingest")
    public IngestDtos.IngestResult ingest(@PathVariable("id") Long id,
                                          @RequestBody IngestDtos.IngestRequest req,
                                          @AuthenticationPrincipal LoginUser principal) {
        return ingestService.ingest(id, requireUserId(principal), req);
    }

    /**
     * 上传文件入库：PDF / DOCX / PPTX / TXT / MD → 抽文本 → 切片 → 嵌入 → 向量。
     *
     * <p>★ 用 {@code POST} + multipart，而不是把 base64 塞进 JSON：省一次 33% 的膨胀，
     * 也让 {@code spring.servlet.multipart.*} 的上限真正生效。
     */
    @PostMapping(value = "/{id}/ingest-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public IngestDtos.IngestResult ingestFile(@PathVariable("id") Long id,
                                              @RequestPart("file") MultipartFile file,
                                              @RequestParam(value = "chapter", required = false) String chapter,
                                              @AuthenticationPrincipal LoginUser principal) {
        Long userId = requireUserId(principal);
        // ★ 先鉴权再读字节与解析 PDF/Office，避免未授权请求触发大文件解码消耗 CPU/内存
        ingestService.requireWritable(id, userId);
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("上传文件为空");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (java.io.IOException e) {
            throw ApiException.badRequest("读取上传文件失败：" + e.getMessage());
        }
        String text = extractor.extract(file.getOriginalFilename(), bytes);
        return ingestService.ingest(id, userId, new IngestDtos.IngestRequest(text, chapter));
    }

    /** 切片列表与预览。 */
    @GetMapping("/{id}/chunks")
    public IngestDtos.ChunkList chunks(@PathVariable("id") Long id,
                                       @AuthenticationPrincipal LoginUser principal) {
        return ingestService.chunks(id, requireUserId(principal));
    }

    private Long requireUserId(LoginUser principal) {
        if (principal == null) {
            throw ApiException.unauthorized("未认证：请先登录");
        }
        return principal.getUserId();
    }
}

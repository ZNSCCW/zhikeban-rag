package com.zhikeban.bishe.controller;

import com.zhikeban.bishe.domain.entity.Material;
import com.zhikeban.bishe.security.LoginUser;
import com.zhikeban.bishe.service.DocumentTextExtractor;
import com.zhikeban.bishe.service.IngestService;
import com.zhikeban.bishe.service.MaterialService;
import com.zhikeban.bishe.web.ApiException;
import com.zhikeban.bishe.web.dto.IngestDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * `MaterialController` 单测——列表 / 新建 / 详情 / 改 / 删除 / **入库 / 切片 / 文件入库**。
 * ★ 每个端点都必须把登录用户传下去：可见性与写权限在服务层判定。
 */
class MaterialControllerTest {

    private MaterialService materialService;
    private IngestService ingestService;
    private DocumentTextExtractor extractor;
    private MaterialController controller;
    private final LoginUser principal = new LoginUser(7L, "user-7");

    @BeforeEach
    void setUp() {
        materialService = mock(MaterialService.class);
        ingestService = mock(IngestService.class);
        extractor = mock(DocumentTextExtractor.class);
        controller = new MaterialController(materialService, ingestService, extractor);
    }

    private static Material material(long id) {
        Material m = new Material();
        m.setId(id);
        m.setName("甲.pdf");
        return m;
    }

    @Test
    void listAndDetailPassTheAuthenticatedUser() {
        when(materialService.list(2L, 7L)).thenReturn(List.of(material(1L)));
        assertThat(controller.list(2L, principal)).hasSize(1);

        when(materialService.detail(1L, 7L)).thenReturn(material(1L));
        assertThat(controller.detail(1L, principal).getId()).isEqualTo(1L);
    }

    @Test
    void createRequiresAuthentication() {
        assertThatThrownBy(() -> controller.create(new Material(), null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(401));
    }

    @Test
    void createUsesTheAuthenticatedUserIdAsUploader() {
        Material req = material(0L);
        when(materialService.create(req, 7L)).thenReturn(material(1L));

        assertThat(controller.create(req, principal).getId()).isEqualTo(1L);
        verify(materialService).create(req, 7L);
    }

    @Test
    void updateAndDeletePassTheAuthenticatedUser() {
        Material req = material(0L);
        when(materialService.update(1L, 7L, req)).thenReturn(material(1L));
        assertThat(controller.update(1L, req, principal).getId()).isEqualTo(1L);

        Map<String, Object> body = controller.delete(1L, principal);
        verify(materialService).delete(1L, 7L);
        assertThat(body).containsEntry("deleted", true).containsEntry("id", 1L);
    }

    @Test
    void ingestDelegatesWithTheAuthenticatedUser() {
        IngestDtos.IngestRequest req = new IngestDtos.IngestRequest("正文", "第1章");
        IngestDtos.IngestResult expected = new IngestDtos.IngestResult(1L, 2, 2, 1024, 2, 1);
        when(ingestService.ingest(1L, 7L, req)).thenReturn(expected);

        assertThat(controller.ingest(1L, req, principal)).isSameAs(expected);
    }

    @Test
    void ingestFileChecksWritePermissionThenExtractsAndIngests() {
        MockMultipartFile file = new MockMultipartFile("file", "讲义.pdf", "application/pdf",
                "PDF-BYTES".getBytes());
        when(extractor.extract(eq("讲义.pdf"), any(byte[].class))).thenReturn("抽出来的正文");
        IngestDtos.IngestResult expected = new IngestDtos.IngestResult(1L, 1, 1, 1024, 6, 1);
        when(ingestService.ingest(eq(1L), eq(7L), any(IngestDtos.IngestRequest.class))).thenReturn(expected);

        assertThat(controller.ingestFile(1L, file, "第2章", principal)).isSameAs(expected);

        var order = inOrder(ingestService, extractor);
        order.verify(ingestService).requireWritable(1L, 7L);
        order.verify(extractor).extract(eq("讲义.pdf"), any(byte[].class));
        order.verify(ingestService).ingest(1L, 7L, new IngestDtos.IngestRequest("抽出来的正文", "第2章"));
    }

    @Test
    void ingestFileRejectsUnauthorizedUserBeforeExtractingFile() {
        MockMultipartFile file = new MockMultipartFile("file", "恶意大文件.pdf", "application/pdf",
                "PDF-BYTES".getBytes());
        doThrow(ApiException.forbidden("只有授课教师或资料上传者可以导入资料内容"))
                .when(ingestService).requireWritable(1L, 7L);

        assertThatThrownBy(() -> controller.ingestFile(1L, file, "第2章", principal))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
        verify(extractor, never()).extract(anyString(), any(byte[].class));
        verify(ingestService, never()).ingest(any(), any(), any());
    }

    @Test
    void ingestFileRejectsEmptyUpload() {
        MockMultipartFile empty = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);

        assertThatThrownBy(() -> controller.ingestFile(1L, empty, null, principal))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
        verify(extractor, never()).extract(anyString(), any(byte[].class));
    }

    @Test
    void chunksDelegatesWithTheAuthenticatedUser() {
        IngestDtos.ChunkList expected = new IngestDtos.ChunkList(1L, 0, List.of());
        when(ingestService.chunks(1L, 7L)).thenReturn(expected);

        assertThat(controller.chunks(1L, principal)).isSameAs(expected);
    }

    @Test
    void unauthenticatedRequestsAreRejectedBeforeTouchingTheServices() {
        assertThatThrownBy(() -> controller.list(2L, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(401));
        assertThatThrownBy(() -> controller.ingest(1L, new IngestDtos.IngestRequest("x", null), null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(401));
    }
}

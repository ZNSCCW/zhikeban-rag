package com.zhikeban.bishe.service;

import com.zhikeban.bishe.domain.entity.Material;
import com.zhikeban.bishe.mapper.MaterialMapper;
import com.zhikeban.bishe.web.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * `MaterialService` 单测——元数据 CRUD ＋ **成员可见性 / 上传者或教师可写**，
 * 以及出参遮蔽 {@code storage_path}、列表补 {@code chunkCount}。
 */
class MaterialServiceTest {

    private MaterialMapper materialMapper;
    private CourseService courseService;
    private IngestService ingestService;
    private MaterialService service;

    @BeforeEach
    void setUp() {
        materialMapper = mock(MaterialMapper.class);
        courseService = mock(CourseService.class);
        ingestService = mock(IngestService.class);
        service = new MaterialService(materialMapper, courseService, ingestService);
        when(ingestService.chunkCounts(any())).thenReturn(Map.of());
    }

    private static Material material(long id, String name, String storagePath) {
        Material m = new Material();
        m.setId(id);
        m.setCourseId(2L);
        m.setName(name);
        m.setType("PDF");
        m.setUploaderId(7L);
        m.setStoragePath(storagePath);
        return m;
    }

    @Test
    void listRequiresACourseIdAndMembership() {
        assertThatThrownBy(() -> service.list(null, 7L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));

        when(materialMapper.selectList(any())).thenReturn(List.of(material(1L, "甲.pdf", "local://a")));
        service.list(2L, 7L);

        verify(courseService).requireMember(2L, 7L);
    }

    @Test
    void listHidesStoragePathAndFillsChunkCount() {
        when(materialMapper.selectList(any())).thenReturn(List.of(
                material(1L, "甲.pdf", "local://a"),
                material(2L, "乙.pdf", "local://b")));
        when(ingestService.chunkCounts(any())).thenReturn(Map.of(1L, 12));

        List<Material> rows = service.list(2L, 7L);

        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(m -> assertThat(m.getStoragePath()).isNull());
        assertThat(rows.get(0).getChunkCount()).isEqualTo(12);
        assertThat(rows.get(1).getChunkCount()).isZero();
    }

    @Test
    void detailRequiresMembershipAndHidesStoragePath() {
        when(materialMapper.selectById(1L)).thenReturn(material(1L, "甲.pdf", "local://a"));

        Material m = service.detail(1L, 7L);

        assertThat(m.getStoragePath()).isNull();
        assertThat(m.getChunkCount()).isZero();
        verify(courseService).requireMember(2L, 7L);

        when(materialMapper.selectById(9L)).thenReturn(null);
        assertThatThrownBy(() -> service.detail(9L, 7L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(404));
    }

    @Test
    void createValidatesCourseAndNameAndForcesTheUploader() {
        Material noCourse = new Material();
        noCourse.setName("甲.pdf");
        assertThatThrownBy(() -> service.create(noCourse, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));

        Material noName = new Material();
        noName.setCourseId(2L);
        assertThatThrownBy(() -> service.create(noName, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));

        Material req = new Material();
        req.setCourseId(2L);
        req.setName("  乙.pdf ");
        req.setUploaderId(999L);
        service.create(req, 7L);

        ArgumentCaptor<Material> captor = ArgumentCaptor.forClass(Material.class);
        verify(materialMapper).insert(captor.capture());
        assertThat(captor.getValue().getUploaderId()).isEqualTo(7L);
        assertThat(captor.getValue().getName()).isEqualTo("乙.pdf");
        assertThat(captor.getValue().getParseStatus()).isZero();
        verify(courseService).requireMember(2L, 7L);
    }

    @Test
    void updateIsAllowedForTheUploaderAndForTheTeacher() {
        when(materialMapper.selectById(1L)).thenReturn(material(1L, "甲.pdf", "local://a"));
        Material req = new Material();
        req.setName("改名");

        service.update(1L, 7L, req);
        assertThat(req.getName()).isEqualTo("改名");

        when(materialMapper.selectById(2L)).thenReturn(material(2L, "乙.pdf", "local://b"));
        when(courseService.isTeacher(2L, 9L)).thenReturn(true);
        service.update(2L, 9L, req);
        verify(materialMapper, org.mockito.Mockito.times(2)).updateById(any(Material.class));
    }

    @Test
    void updateAndDeleteAreForbiddenForOutsiders() {
        when(materialMapper.selectById(1L)).thenReturn(material(1L, "甲.pdf", "local://a"));
        when(courseService.isTeacher(2L, 9L)).thenReturn(false);

        assertThatThrownBy(() -> service.update(1L, 9L, new Material()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
        assertThatThrownBy(() -> service.delete(1L, 9L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
        verify(materialMapper, never()).deleteById(anyLong());
    }

    @Test
    void deletePurgesChunksAndVectorsBeforeRemovingTheRow() {
        when(materialMapper.selectById(1L)).thenReturn(material(1L, "甲.pdf", "local://a"));

        service.delete(1L, 7L);

        verify(ingestService).purge(1L);
        verify(materialMapper).deleteById(1L);
    }
}

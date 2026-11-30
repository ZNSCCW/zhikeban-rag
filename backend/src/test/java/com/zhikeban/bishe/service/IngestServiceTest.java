package com.zhikeban.bishe.service;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * `IngestService` 单测——**资料入库这条路以前根本不存在**，这里把它的关键行为钉住：
 * 段落优先切片 → 先嵌入（失败不落库）→ 覆盖旧切片与旧向量 → 写切片 → 写向量 → 回写解析状态。
 */
class IngestServiceTest {

    private static final int CHUNK_SIZE = 8;
    private static final int CHUNK_OVERLAP = 0;
    private static final int MAX_CHARS = 1000;
    private static final int MAX_CHUNKS = 10;

    private MaterialMapper materialMapper;
    private MaterialChunkMapper chunkMapper;
    private VectorStore vectorStore;
    private EmbeddingClient embeddingClient;
    private CourseService courseService;
    private IngestService service;
    private final AtomicLong idSeq = new AtomicLong(100);

    @BeforeEach
    void setUp() {
        materialMapper = mock(MaterialMapper.class);
        chunkMapper = mock(MaterialChunkMapper.class);
        vectorStore = mock(VectorStore.class);
        embeddingClient = mock(EmbeddingClient.class);
        courseService = mock(CourseService.class);
        service = new IngestService(materialMapper, chunkMapper, vectorStore, embeddingClient,
                courseService, new ObjectMapper(),
                CHUNK_SIZE, CHUNK_OVERLAP, MAX_CHARS, MAX_CHUNKS);

        when(materialMapper.selectById(1L)).thenReturn(material());
        when(embeddingClient.embed(any())).thenReturn(new float[]{0.1f, 0.2f});
        when(vectorStore.upsert(anyList())).thenAnswer(invocation -> {
            List<?> records = invocation.getArgument(0);
            return records.size();
        });
        when(chunkMapper.insert(any(MaterialChunk.class))).thenAnswer(invocation -> {
            MaterialChunk c = invocation.getArgument(0);
            c.setId(idSeq.incrementAndGet());
            return 1;
        });
    }

    private static Material material() {
        Material m = new Material();
        m.setId(1L);
        m.setCourseId(2L);
        m.setName("第1章.txt");
        m.setUploaderId(7L);
        m.setChapter("第1章");
        return m;
    }

    private static IngestDtos.IngestRequest req(String text) {
        return new IngestDtos.IngestRequest(text, null);
    }

    @Test
    void ingestRejectsBlankText() {
        // 上传者 7L ⇒ 有写权限，问题只在文本
        assertThatThrownBy(() -> service.ingest(1L, 7L, req("   ")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void ingestRejectsTextOverTheConfiguredLimit() {
        String tooLong = "字".repeat(MAX_CHARS + 1);
        assertThatThrownBy(() -> service.ingest(1L, 7L, req(tooLong)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void ingestRejectsTooManyChunks() {
        // 每段 8 字符（正好一片），11 段 ⇒ 11 片 > 上限 10
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < MAX_CHUNKS + 1; i++) {
            sb.append("ABCDEFGH").append('\n');
        }
        assertThatThrownBy(() -> service.ingest(1L, 7L, req(sb.toString())))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void nonMemberNonUploaderIsForbiddenBeforeEmbedding() {
        when(courseService.isTeacher(2L, 9L)).thenReturn(false);

        assertThatThrownBy(() -> service.ingest(1L, 9L, req("正文")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
        verify(embeddingClient, never()).embed(any());
    }

    @Test
    void ingestionWritesChunksVectorsAndUpdatesParseStatus() {
        IngestDtos.IngestResult result = service.ingest(1L, 7L, req("12345678\nABCDEFGH"));

        assertThat(result.chunks()).isEqualTo(2);
        assertThat(result.embedded()).isEqualTo(2);
        assertThat(result.dim()).isEqualTo(2);
        assertThat(result.parseStatus()).isEqualTo(1);

        ArgumentCaptor<MaterialChunk> chunks = ArgumentCaptor.forClass(MaterialChunk.class);
        verify(chunkMapper, org.mockito.Mockito.times(2)).insert(chunks.capture());
        assertThat(chunks.getAllValues()).extracting(MaterialChunk::getChunkIndex).containsExactly(0, 1);
        assertThat(chunks.getAllValues()).allSatisfy(c -> assertThat(c.getMaterialId()).isEqualTo(1L));
        assertThat(chunks.getAllValues()).allSatisfy(c -> assertThat(c.getChapter()).isEqualTo("第1章"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<VectorRecord>> vectors = ArgumentCaptor.forClass(List.class);
        verify(vectorStore).upsert(vectors.capture());
        assertThat(vectors.getValue()).hasSize(2);
        assertThat(vectors.getValue()).allSatisfy(r -> assertThat(r.courseId()).isEqualTo(2L));

        ArgumentCaptor<Material> updated = ArgumentCaptor.forClass(Material.class);
        verify(materialMapper).updateById(updated.capture());
        assertThat(updated.getValue().getParseStatus()).isEqualTo(1);
    }

    @Test
    void ingestionReplacesOldChunksAndVectorsBeforeWriting() {
        when(chunkMapper.selectIdsByMaterialId(1L)).thenReturn(List.of(41L, 42L));

        service.ingest(1L, 7L, req("新正文"));

        verify(vectorStore).delete(List.of(41L, 42L));
        verify(chunkMapper).deleteByMaterialId(1L);
    }

    @Test
    void embeddingFailureLeavesNoChunksBehind() {
        when(embeddingClient.embed(any())).thenThrow(new IllegalStateException("Ollama 不可用"));

        assertThatThrownBy(() -> service.ingest(1L, 7L, req("正文")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(503));

        verify(chunkMapper, never()).insert(any(MaterialChunk.class));
        verify(vectorStore, never()).upsert(anyList());
    }

    @Test
    void chunksAreReadableOnlyByCourseMembers() {
        when(chunkMapper.selectList(any())).thenReturn(List.of(chunkRow("正文")));

        IngestDtos.ChunkList list = service.chunks(1L, 7L);

        assertThat(list.count()).isEqualTo(1);
        assertThat(list.chunks().get(0).preview()).isEqualTo("正文");
        verify(courseService).requireMember(2L, 7L);
    }

    private static MaterialChunk chunkRow(String content) {
        MaterialChunk c = new MaterialChunk();
        c.setId(5L);
        c.setMaterialId(1L);
        c.setChunkIndex(0);
        c.setChapter("第1章");
        c.setContent(content);
        return c;
    }

    @Test
    void chunkCountsAreAggregatedInOneQuery() {
        when(chunkMapper.selectMaps(any())).thenReturn(List.of(
                Map.of("materialId", 1L, "cnt", 12L),
                Map.of("materialId", 2L, "cnt", 3L)));

        Map<Long, Integer> counts = service.chunkCounts(List.of(1L, 2L));

        assertThat(counts).containsEntry(1L, 12).containsEntry(2L, 3);
        assertThat(service.chunkCounts(List.of())).isEmpty();
    }

    @Test
    void purgeRemovesVectorsThenChunks() {
        when(chunkMapper.selectIdsByMaterialId(1L)).thenReturn(List.of(9L));
        when(chunkMapper.deleteByMaterialId(1L)).thenReturn(1);

        assertThat(service.purge(1L)).isEqualTo(1);

        verify(vectorStore).delete(List.of(9L));
        verify(chunkMapper).deleteByMaterialId(1L);
    }

    @Test
    void purgeKeepsGoingWhenVectorDeletionFails() {
        when(chunkMapper.selectIdsByMaterialId(1L)).thenReturn(List.of(9L));
        when(vectorStore.delete(any())).thenThrow(new IllegalStateException("向量库挂了"));
        when(chunkMapper.deleteByMaterialId(1L)).thenReturn(1);

        assertThat(service.purge(1L)).isEqualTo(1);
        verify(chunkMapper).deleteByMaterialId(1L);
    }

    @Test
    void chunkingIsDrivenByTheConfiguredSize() {
        // 50 字符、切片 8 ⇒ 至少 7 片（窗口步长 8，末段可能更短）
        IngestDtos.IngestResult result = service.ingest(1L, 7L, req("字".repeat(50)));

        assertThat(result.chunks()).isGreaterThanOrEqualTo(7);
    }

    @Test
    void unknownMaterialIs404() {
        when(materialMapper.selectById(9L)).thenReturn(null);

        assertThatThrownBy(() -> service.ingest(9L, 7L, req("正文")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(404));
    }

    @Test
    void emptyRequestIsRejected() {
        assertThatThrownBy(() -> service.ingest(1L, 7L, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }
}

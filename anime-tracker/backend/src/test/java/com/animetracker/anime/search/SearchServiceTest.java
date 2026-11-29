package com.animetracker.anime.search;

import com.animetracker.anime.domain.Anime;
import com.animetracker.anime.repository.AnimeRepository;
import com.animetracker.common.config.SemanticSearchProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 三种检索方式的组装逻辑.
 *
 * <p>要守的三件事：融合顺序、降级语义（HYBRID 降级 vs SEMANTIC 抛错）、
 * 以及"结果只认 subjectId、实体缺失时跳过"。
 */
class SearchServiceTest {

    private EmbeddingClient client;
    private VectorIndex index;
    private AnimeRepository repo;
    private SemanticSearchProperties props;
    private SearchService service;

    @BeforeEach
    void setUp() {
        client = mock(EmbeddingClient.class);
        index = mock(VectorIndex.class);
        repo = mock(AnimeRepository.class);
        props = new SemanticSearchProperties();
        props.setTopK(50);
        service = new SearchService(client, index, repo, props);
    }

    private static Anime anime(int id) {
        return Anime.builder().id(id).title("T" + id).titleCn("C" + id).build();
    }

    private static Map<Integer, Double> vec(Object... pairs) {
        Map<Integer, Double> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            m.put((Integer) pairs[i], (Double) pairs[i + 1]);
        }
        return m;
    }

    private void keywordReturns(Integer... ids) {
        when(repo.searchByKeywordPattern(anyString()))
                .thenReturn(java.util.Arrays.stream(ids).map(SearchServiceTest::anime).toList());
    }

    @Test
    @DisplayName("HYBRID：两路都命中的排最前，其余按各自名次")
    void hybridFusesAndOrders() {
        keywordReturns(1, 2, 3);
        when(client.available()).thenReturn(true);
        when(client.embed(anyList())).thenReturn(List.of(new float[]{0.1f}));
        when(index.search(any(), eq(50))).thenReturn(vec(2, 0.90, 4, 0.80));
        when(repo.findAllById(any())).thenReturn(List.of(anime(1), anime(2), anime(3), anime(4)));

        SearchOutcome out = service.search("q", SearchMode.HYBRID, 10);

        assertThat(out.hits()).extracting(SearchHit::subjectId).containsExactly(2, 1, 4, 3);
        assertThat(out.sources()).containsEntry("keyword", 3).containsEntry("vector", 2);
        assertThat(out.degraded()).isFalse();
        assertThat(out.hits().get(0).matchedBy()).containsExactlyInAnyOrder("keyword", "vector");
        assertThat(out.hits().get(0).similarity()).isEqualTo(0.90);
        assertThat(out.hits().get(1).similarity()).isNull();
    }

    @Test
    @DisplayName("KEYWORD：完全不碰 embedding 与向量索引")
    void keywordModeTouchesNothingElse() {
        keywordReturns(1, 2);
        when(repo.findAllById(any())).thenReturn(List.of(anime(1), anime(2)));

        SearchOutcome out = service.search("q", SearchMode.KEYWORD, 10);

        assertThat(out.hits()).extracting(SearchHit::subjectId).containsExactly(1, 2);
        verifyNoInteractions(client);
        verifyNoInteractions(index);
    }

    @Test
    @DisplayName("SEMANTIC：不走关键词路径")
    void semanticModeSkipsKeyword() {
        when(client.available()).thenReturn(true);
        when(client.embed(anyList())).thenReturn(List.of(new float[]{0.1f}));
        when(index.search(any(), eq(50))).thenReturn(vec(7, 0.9));
        when(repo.findAllById(any())).thenReturn(List.of(anime(7)));

        SearchOutcome out = service.search("q", SearchMode.SEMANTIC, 10);

        assertThat(out.hits()).extracting(SearchHit::subjectId).containsExactly(7);
        verify(repo, never()).searchByKeywordPattern(anyString());
    }

    @Test
    @DisplayName("HYBRID 降级：向量不可用时用关键词出结果，并标记 degraded")
    void hybridDegradesWhenVectorUnavailable() {
        keywordReturns(1, 2);
        when(client.available()).thenReturn(false);
        when(repo.findAllById(any())).thenReturn(List.of(anime(1), anime(2)));

        SearchOutcome out = service.search("q", SearchMode.HYBRID, 10);

        assertThat(out.degraded()).isTrue();
        assertThat(out.reason()).contains("未启用");
        assertThat(out.hits()).extracting(SearchHit::subjectId).containsExactly(1, 2);
        assertThat(out.sources()).doesNotContainKey("vector");
    }

    @Test
    @DisplayName("SEMANTIC 不可用：抛错，不拿空列表冒充没找到")
    void semanticFailsLoudly() {
        when(client.available()).thenReturn(false);

        assertThatThrownBy(() -> service.search("q", SearchMode.SEMANTIC, 10))
                .isInstanceOf(SearchUnavailableException.class);
    }

    @Test
    @DisplayName("实体缺失：向量表里残留的 id 直接跳过，不返回空标题")
    void skipsMissingEntities() {
        when(client.available()).thenReturn(true);
        when(client.embed(anyList())).thenReturn(List.of(new float[]{0.1f}));
        when(index.search(any(), eq(50))).thenReturn(vec(7, 0.9, 8, 0.8));
        when(repo.findAllById(any())).thenReturn(List.of(anime(8)));

        SearchOutcome out = service.search("q", SearchMode.SEMANTIC, 10);

        assertThat(out.hits()).extracting(SearchHit::subjectId).containsExactly(8);
    }

    @Test
    @DisplayName("exact-first：与中文名完全相等的条目置顶，即使融合分不是最高")
    void exactMatchGoesFirst() {
        props.getFusion().setExactFirst(true);
        keywordReturns(1, 2);
        when(client.available()).thenReturn(true);
        when(client.embed(anyList())).thenReturn(List.of(new float[]{0.1f}));
        when(index.search(any(), eq(50))).thenReturn(vec(2, 0.90));
        Anime a1 = Anime.builder().id(1).title("T1").titleCn("甲").build();
        Anime a2 = Anime.builder().id(2).title("T2").titleCn("乙").build();
        when(repo.findAllById(any())).thenReturn(List.of(a1, a2));

        SearchOutcome on = service.search("甲", SearchMode.HYBRID, 10);
        assertThat(on.hits()).extracting(SearchHit::subjectId).containsExactly(1, 2);

        // 关掉后回到融合分排序：向量第 1 的 2 在前
        props.getFusion().setExactFirst(false);
        SearchOutcome off = service.search("甲", SearchMode.HYBRID, 10);
        assertThat(off.hits()).extracting(SearchHit::subjectId).containsExactly(2, 1);
    }

    @Test
    @DisplayName("keyword-weight：权重 >1 时关键词第 1 压过向量第 1")
    void keywordWeightBreaksTie() {
        props.getFusion().setKeywordWeight(2.0);
        keywordReturns(1);
        when(client.available()).thenReturn(true);
        when(client.embed(anyList())).thenReturn(List.of(new float[]{0.1f}));
        when(index.search(any(), eq(50))).thenReturn(vec(2, 0.90));
        when(repo.findAllById(any())).thenReturn(List.of(anime(1), anime(2)));

        SearchOutcome out = service.search("q", SearchMode.HYBRID, 10);

        assertThat(out.hits()).extracting(SearchHit::subjectId).containsExactly(1, 2);
    }

    @Test
    @DisplayName("空查询：直接参数错误")
    void rejectsBlankQuery() {
        assertThatThrownBy(() -> service.search("  ", SearchMode.KEYWORD, 10))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

package com.animetracker.agent.tool;

import com.animetracker.agent.llm.ToolCall;
import com.animetracker.anime.domain.Anime;
import com.animetracker.anime.repository.AnimeRepository;
import com.animetracker.anime.search.SearchHit;
import com.animetracker.anime.search.SearchMode;
import com.animetracker.anime.search.SearchOutcome;
import com.animetracker.anime.search.SearchService;
import com.animetracker.anime.search.SearchUnavailableException;
import com.animetracker.common.config.SemanticSearchProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 语义检索工具的契约.
 *
 * <p>守四件事：开关（关闭时工具不出现）、参数校验、返回值形状、以及降级信息必须
 * 传到模型手里 —— 最后这条最容易漏：结果不完整却不说，模型会当成全集。
 */
class SemanticToolsTest {

    private SearchService searchService;
    private AnimeRepository repo;
    private SemanticSearchProperties props;
    private SemanticTools tools;

    @BeforeEach
    void setUp() {
        searchService = mock(SearchService.class);
        repo = mock(AnimeRepository.class);
        props = new SemanticSearchProperties();
        props.setEnabled(true);
        tools = new SemanticTools(searchService, repo, props);
    }

    private ToolDefinition onlyTool() {
        List<ToolDefinition> list = tools.tools();
        assertThat(list).hasSize(1);
        return list.get(0);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> run(ToolCall call) throws Exception {
        return (Map<String, Object>) onlyTool().getExecutor().execute(call, null);
    }

    private static ToolCall call(Map<String, Object> args) {
        return new ToolCall("c1", "semantic_search", new LinkedHashMap<>(args));
    }

    private static SearchOutcome outcome(SearchMode mode, boolean degraded) {
        SearchHit hit = new SearchHit(400602, "葬送のフリーレン", "葬送的芙莉莲",
                0.016393442, 0.6281, Set.of("keyword", "vector"));
        return new SearchOutcome("节奏慢", mode, List.of(hit),
                Map.of("keyword", 3, "vector", 50), degraded,
                degraded ? "语义检索未启用" : null, 12);
    }

    @Test
    @DisplayName("关闭时不注册：模型看不到一个永远失败的符号")
    void notRegisteredWhenDisabled() {
        props.setEnabled(false);
        assertThat(tools.tools()).isEmpty();
    }

    @Test
    @DisplayName("schema：query 必填，mode 是枚举")
    @SuppressWarnings("unchecked")
    void schemaHasRequiredQueryAndModeEnum() {
        Map<String, Object> schema = onlyTool().getSpec().getInputSchema();
        assertThat(schema.get("required")).isEqualTo(List.of("query"));
        Map<String, Object> propsMap = (Map<String, Object>) schema.get("properties");
        Map<String, Object> mode = (Map<String, Object>) propsMap.get("mode");
        assertThat(mode.get("enum")).isEqualTo(List.of("hybrid", "semantic"));
    }

    @Test
    @DisplayName("正常调用：返回 id/score/matchedBy，分数截到 4 位")
    void returnsBriefWithScore() throws Exception {
        when(searchService.search(eq("节奏慢"), eq(SearchMode.HYBRID), anyInt()))
                .thenReturn(outcome(SearchMode.HYBRID, false));
        when(repo.findAllById(any())).thenReturn(List.of(
                Anime.builder().id(400602).title("葬送のフリーレン").titleCn("葬送的芙莉莲").build()));

        Map<String, Object> out = run(call(Map.of("query", "节奏慢")));

        assertThat(out).containsEntry("mode", "hybrid").containsEntry("count", 1);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> list = (List<Map<String, Object>>) out.get("list");
        assertThat(list).hasSize(1);
        assertThat(list.get(0)).containsEntry("id", 400602)
                .containsEntry("type", "anime")
                .containsEntry("score", 0.0164)
                .containsEntry("similarity", 0.6281)
                .containsEntry("matchedBy", Set.of("keyword", "vector"));
    }

    @Test
    @DisplayName("降级：必须把 degraded 与原因带给模型")
    void passesDegradedInfo() throws Exception {
        when(searchService.search(anyString(), any(), anyInt()))
                .thenReturn(outcome(SearchMode.HYBRID, true));
        when(repo.findAllById(any())).thenReturn(List.of());

        Map<String, Object> out = run(call(Map.of("query", "x")));

        assertThat(out).containsEntry("degraded", true).containsKey("reason").containsKey("hint");
    }

    @Test
    @DisplayName("limit 越界被夹到 20；空查询与非法 mode 报参数错误")
    void validatesArguments() throws Exception {
        when(searchService.search(anyString(), any(), anyInt())).thenReturn(outcome(SearchMode.HYBRID, false));
        when(repo.findAllById(any())).thenReturn(List.of());

        run(call(Map.of("query", "x", "limit", 100)));
        ArgumentCaptor<Integer> captor = ArgumentCaptor.forClass(Integer.class);
        verify(searchService).search(eq("x"), eq(SearchMode.HYBRID), captor.capture());
        assertThat(captor.getValue()).isEqualTo(20);

        assertThatThrownBy(() -> run(call(Map.of("query", "  "))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> run(call(Map.of("query", "x", "mode", "bm25"))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(searchService, never()).search(eq("x"), eq(SearchMode.SEMANTIC), anyInt());
    }

    @Test
    @DisplayName("语义不可用：异常原样上抛（工具层不吞）")
    void propagatesUnavailable() {
        when(searchService.search(anyString(), any(), anyInt()))
                .thenThrow(new SearchUnavailableException("语义索引尚未建立"));

        assertThatThrownBy(() -> run(call(Map.of("query", "x"))))
                .isInstanceOf(SearchUnavailableException.class)
                .hasMessageContaining("索引尚未建立");
    }
}

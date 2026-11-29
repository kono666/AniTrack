package com.animetracker.agent.tool;

import com.animetracker.agent.tool.ToolDefinition.Access;
import com.animetracker.anime.domain.Anime;
import com.animetracker.anime.repository.AnimeRepository;
import com.animetracker.anime.search.SearchHit;
import com.animetracker.anime.search.SearchMode;
import com.animetracker.anime.search.SearchOutcome;
import com.animetracker.anime.search.SearchService;
import com.animetracker.common.config.SemanticSearchProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 语义检索工具 —— 计划里那块「助手要能按描述找番」的能力.
 *
 * <p>三个决定（设计文档 `设计-semantic_search工具接口.md` 有完整理由）：
 * <ul>
 *   <li><b>只在开启时注册</b>：dev 的 H2 没有向量表，暴露一个永远报错的工具
 *       只会让模型反复调用、浪费轮次；{@link #tools()} 在关闭时返回空列表；</li>
 *   <li><b>一个工具、两种模式</b>：默认 hybrid，留一个 semantic 开关供对照 ——
 *       做三个工具会给路由实验引入额外的提示词差异；</li>
 *   <li><b>复用 {@link ToolViews#animeBrief}</b>：前端卡片与 token 预算都按它算，
 *       这里只补 score / similarity / matchedBy 三个字段。</li>
 * </ul>
 */
@Component
public class SemanticTools implements ToolProvider {

    private final SearchService searchService;
    private final AnimeRepository animeRepository;
    private final SemanticSearchProperties props;

    public SemanticTools(SearchService searchService, AnimeRepository animeRepository,
                         SemanticSearchProperties props) {
        this.searchService = searchService;
        this.animeRepository = animeRepository;
        this.props = props;
    }

    @Override
    public List<ToolDefinition> tools() {
        if (!props.isEnabled()) {
            return List.of();
        }
        return List.of(semanticSearch());
    }

    private ToolDefinition semanticSearch() {
        return ToolDefinition.builder()
                .name("semantic_search")
                .description("按语义检索番剧。当用户用描述性语言找作品（如「节奏慢、主角成长线清晰、篇幅不长」），"
                        + "或输入的名字拼写不准、有错字、只有模糊印象时使用。"
                        + "如果你已经知道确切片名，用 search_anime 更快更便宜。"
                        + "返回结果带 id，后续查详情、加追番都用这个 id。")
                .access(Access.PUBLIC)
                .stringParam("query", "用户想找的内容，原样传用户的说法即可，不要自己改写或翻译", true)
                .intParam("limit", "返回条数，默认 8，最大 20", false)
                .enumParam("mode", "检索方式。默认 hybrid（关键词+向量融合）；只有需要纯语义对比时才用 semantic",
                        false, "hybrid", "semantic")
                .executor((call, user) -> {
                    String query = call.str("query", "");
                    if (query.isBlank()) {
                        throw new IllegalArgumentException("查询词不能为空");
                    }
                    int limit = clamp(call.integer("limit", 8), 1, 20);
                    SearchMode mode = parseMode(call.str("mode", "hybrid"));

                    SearchOutcome outcome = searchService.search(query, mode, limit);

                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("query", outcome.query());
                    out.put("mode", mode.name().toLowerCase());
                    out.put("count", outcome.hits().size());
                    out.put("sources", outcome.sources());
                    if (outcome.degraded()) {
                        // 降级必须告诉模型"结果不完整"，否则它会当成全集
                        out.put("degraded", true);
                        out.put("reason", outcome.reason());
                        out.put("hint", "语义检索暂不可用，本次只用了关键词结果");
                    }
                    out.put("list", toBriefList(outcome.hits()));
                    if (outcome.hits().isEmpty()) {
                        out.put("hint", "没有语义相近的结果，可以换个说法，或用 search_anime 按片名查");
                    }
                    return out;
                })
                .build();
    }

    /** SearchHit 只带标题；卡片要封面、评分、标签，按 id 取一次实体再走统一视图 */
    private List<Map<String, Object>> toBriefList(List<SearchHit> hits) {
        if (hits.isEmpty()) {
            return List.of();
        }
        List<Integer> ids = hits.stream().map(SearchHit::subjectId).toList();
        Map<Integer, Anime> byId = animeRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Anime::getId, Function.identity(), (a, b) -> a));

        List<Map<String, Object>> out = new ArrayList<>(hits.size());
        for (SearchHit h : hits) {
            Anime a = byId.get(h.subjectId());
            Map<String, Object> item = a == null
                    ? new LinkedHashMap<>(Map.of(ToolViews.TYPE_KEY, ToolViews.TYPE_ANIME,
                    "id", h.subjectId(), "name", h.title()))
                    : new LinkedHashMap<>(ToolViews.animeBrief(a));
            // 分数截到 4 位：完整小数是十几位，对模型判断没有帮助，只是白占 token
            item.put("score", round4(h.score()));
            if (h.similarity() != null) {
                item.put("similarity", round4(h.similarity()));
            }
            item.put("matchedBy", h.matchedBy());
            out.add(item);
        }
        return out;
    }

    private static SearchMode parseMode(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase();
        return switch (s) {
            case "", "hybrid" -> SearchMode.HYBRID;
            case "semantic" -> SearchMode.SEMANTIC;
            default -> throw new IllegalArgumentException("mode 只能是 hybrid 或 semantic");
        };
    }

    private static double round4(double v) {
        return Math.round(v * 10_000) / 10_000.0;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}

package com.animetracker.anime.search;

import com.animetracker.anime.domain.Anime;
import com.animetracker.anime.repository.AnimeRepository;
import com.animetracker.common.config.SemanticSearchProperties;
import com.animetracker.common.util.SearchPatterns;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 三种检索方式的统一入口.
 *
 * <p>它是工具与批跑共用的那一层 —— 工具只负责把参数变成方法调用，批跑只负责把结果
 * 变成指标；融合逻辑只有这一份，两边不会各写一套。
 *
 * <p>三条路径：
 * <ul>
 *   <li><b>keyword</b>：标题/中文名/别名的包含匹配，行为与产品现有检索一致
 *       （{@code AnimeRepository.searchByKeywordPattern}，按 id 排序）。</li>
 *   <li><b>vector</b>：BGE-M3 编码后走 pgvector 的 {@code <=>} 余弦距离。</li>
 *   <li><b>融合</b>：RRF，只看名次，不看三套分数的大小。</li>
 * </ul>
 *
 * <p><b>BM25 还没有</b>：中日文要先解决分词（pg_trgm 不够、zhparser 要装扩展），
 * 这是计划里写明的独立风险项。v1 先用现有的包含匹配作为"字面"路径 —— 它本来就是
 * 产品的真实行为，作为基线是诚实的。
 *
 * <p>降级规则：HYBRID 下向量路径失败 → 只用关键词继续，并在结果里标 degraded；
 * SEMANTIC 下失败 → 直接抛 {@link SearchUnavailableException}，不拿空列表冒充"没找到"。
 */
@Service
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

    static final String PATH_KEYWORD = "keyword";
    static final String PATH_VECTOR = "vector";

    private final EmbeddingClient embeddingClient;
    private final VectorIndex vectorIndex;
    private final AnimeRepository animeRepository;
    private final SemanticSearchProperties props;

    public SearchService(EmbeddingClient embeddingClient, VectorIndex vectorIndex,
                         AnimeRepository animeRepository, SemanticSearchProperties props) {
        this.embeddingClient = embeddingClient;
        this.vectorIndex = vectorIndex;
        this.animeRepository = animeRepository;
        this.props = props;
    }

    public SearchOutcome search(String query, SearchMode mode, int limit) {
        long start = System.currentTimeMillis();
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            throw new IllegalArgumentException("查询词不能为空");
        }
        int safeLimit = Math.max(1, Math.min(limit, 50));

        Map<String, List<Integer>> ranked = new LinkedHashMap<>();
        Map<String, Integer> sources = new LinkedHashMap<>();
        Map<Integer, Double> similarities = new HashMap<>();
        boolean degraded = false;
        String reason = null;

        if (mode != SearchMode.SEMANTIC) {
            List<Integer> ids = keywordIds(q);
            ranked.put(PATH_KEYWORD, ids);
            sources.put(PATH_KEYWORD, ids.size());
        }

        if (mode != SearchMode.KEYWORD) {
            try {
                if (!embeddingClient.available()) {
                    throw new SearchUnavailableException("语义检索未启用（enabled=false 或缺少 api-key）");
                }
                float[] vec = embeddingClient.embed(List.of(q)).get(0);
                Map<Integer, Double> found = vectorIndex.search(vec, props.getTopK());
                ranked.put(PATH_VECTOR, new ArrayList<>(found.keySet()));
                sources.put(PATH_VECTOR, found.size());
                similarities.putAll(found);
            } catch (SearchUnavailableException e) {
                if (mode == SearchMode.SEMANTIC) {
                    throw e;
                }
                degraded = true;
                reason = e.getMessage();
                log.warn("语义路径失败, 降级为纯关键词: {}", e.getMessage());
            } catch (RuntimeException e) {
                // 向量表不存在（比如在 H2 上误开了开关）会在这里变成 DataAccessException。
                // 统一折成「不可用」：HYBRID 降级、SEMANTIC 报错，而不是把 500 抛给用户。
                SearchUnavailableException wrapped = new SearchUnavailableException(
                        "向量检索失败: " + e.getMessage(), e);
                if (mode == SearchMode.SEMANTIC) {
                    throw wrapped;
                }
                degraded = true;
                reason = wrapped.getMessage();
                log.warn("向量路径异常, 降级为纯关键词: {}", e.getMessage());
            }
        }

        Map<String, Double> weights = Map.of(PATH_KEYWORD, props.getFusion().getKeywordWeight());
        List<Rrf.Fused> fused = Rrf.fuse(ranked, Rrf.DEFAULT_K, safeLimit, weights);
        boolean exactFirst = mode == SearchMode.HYBRID && props.getFusion().isExactFirst();
        List<SearchHit> hits = toHits(fused, similarities, q, exactFirst);

        // 一条都没有、向量表又是空的：这是"索引没建"，不是"没找到"。
        // 只在结果为空时查一次 count —— 正常情况下不该为这件事多付一次查询。
        if (hits.isEmpty() && mode != SearchMode.KEYWORD && !degraded && vectorIndex.count() == 0) {
            throw new SearchUnavailableException("语义索引尚未建立（anime_embedding 里 0 条向量）");
        }
        return new SearchOutcome(q, mode, hits, sources, degraded, reason,
                System.currentTimeMillis() - start);
    }

    /**
     * 关键词路径：与产品现有检索同一套查询与排序，取前 topK 条。
     *
     * <p>为什么要截断：这个查询没有 limit（产品那边是分页截断），而 RRF 只用名次 ——
     * 传几千条进去只会白白占内存，对结果没有影响。
     */
    private List<Integer> keywordIds(String query) {
        List<Anime> found = animeRepository.searchByKeywordPattern(SearchPatterns.contains(query));
        int cap = Math.max(1, props.getTopK());
        return found.stream().limit(cap).map(Anime::getId).toList();
    }

    /** 融合后的 id → 实体 → 对外的结果对象，保持融合顺序；exactFirst 时精确命中置顶 */
    private List<SearchHit> toHits(List<Rrf.Fused> fused, Map<Integer, Double> similarities,
                                   String query, boolean exactFirst) {
        if (fused.isEmpty()) {
            return List.of();
        }
        List<Integer> ids = fused.stream().map(Rrf.Fused::subjectId).toList();
        Map<Integer, Anime> byId = animeRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Anime::getId, Function.identity(), (a, b) -> a));

        List<SearchHit> out = new ArrayList<>(fused.size());
        List<SearchHit> exact = new ArrayList<>();
        for (Rrf.Fused f : fused) {
            Anime a = byId.get(f.subjectId());
            if (a == null) {
                // 向量表里可能残留已删除的条目（外键是 CASCADE，但历史数据不一定干净）
                continue;
            }
            SearchHit hit = new SearchHit(a.getId(), a.getTitle(), a.getTitleCn(),
                    f.score(), similarities.get(f.subjectId()), f.matchedBy());
            // 稳定分区：精确命中的保持彼此原有的相对顺序，其余也保持原序
            (exactFirst && matchesExactly(a, query) ? exact : out).add(hit);
        }
        if (exactFirst && !exact.isEmpty()) {
            exact.addAll(out);
            return exact;
        }
        return out;
    }

    /** query 与标题/中文名/某个别名完全相等（忽略首尾空白与大小写） */
    private static boolean matchesExactly(Anime a, String query) {
        if (same(a.getTitle(), query) || same(a.getTitleCn(), query)) {
            return true;
        }
        String aliases = a.getAliases();
        if (aliases != null) {
            for (String alias : aliases.split(",")) {
                if (same(alias, query)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean same(String name, String query) {
        return name != null && name.trim().equalsIgnoreCase(query);
    }
}

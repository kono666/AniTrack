package com.animetracker.anime.search;

import java.util.List;
import java.util.Map;

/**
 * 一次检索的完整结果.
 *
 * <p>除了结果本身，还带上三样东西：
 * {@code sources}（每一路召回了多少候选，用来判断融合是不是真的在起作用）、
 * {@code degraded} / {@code reason}（是否降级、为什么）与 {@code elapsedMs}（成本指标）。
 * 这些字段是给实验表与错误归因用的，工具层可以把它们裁掉。
 */
public record SearchOutcome(String query, SearchMode mode, List<SearchHit> hits,
                            Map<String, Integer> sources, boolean degraded, String reason,
                            long elapsedMs) {

    public boolean isEmpty() {
        return hits == null || hits.isEmpty();
    }
}

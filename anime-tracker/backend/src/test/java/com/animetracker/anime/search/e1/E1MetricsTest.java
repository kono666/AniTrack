package com.animetracker.anime.search.e1;

import com.animetracker.anime.search.SearchHit;
import com.animetracker.anime.search.SearchMode;
import com.animetracker.anime.search.SearchOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E1 指标口径.
 *
 * <p>这些数字是要写进论文的，口径一改，历史结果就不能比 —— 所以每条定义都钉死。
 */
class E1MetricsTest {

    private static SearchOutcome outcome(int... ids) {
        List<SearchHit> hits = java.util.Arrays.stream(ids)
                .mapToObj(i -> new SearchHit(i, "T" + i, null, 0.01, null, Set.of("vector")))
                .toList();
        return new SearchOutcome("q", SearchMode.SEMANTIC, hits, Map.of(), false, null, 1);
    }

    @Test
    @DisplayName("rank：1 开始，没出现为 0")
    void computesRank() {
        assertThat(E1Metrics.rank(outcome(5, 6, 7), 5)).isEqualTo(1);
        assertThat(E1Metrics.rank(outcome(5, 6, 7), 7)).isEqualTo(3);
        assertThat(E1Metrics.rank(outcome(5, 6), 9)).isZero();
    }

    @Test
    @DisplayName("汇总：Hit@1 / Recall@5 / Recall@10 / MRR")
    void summarizes() {
        // 名次：1, 3, 0, 12
        E1Metrics.Summary s = E1Metrics.summarize(SearchMode.HYBRID,
                List.of(1, 3, 0, 12), List.of(10L, 20L, 30L, 40L), 0);

        assertThat(s.n()).isEqualTo(4);
        assertThat(s.hit1()).isEqualTo(0.25);
        assertThat(s.recall5()).isEqualTo(0.50);
        assertThat(s.recall10()).isEqualTo(0.50);
        // MRR = (1/1 + 1/3 + 0 + 1/12) / 4
        assertThat(s.mrr()).isCloseTo((1 + 1.0 / 3 + 1.0 / 12) / 4, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(s.avgMs()).isEqualTo(25.0);
    }

    @Test
    @DisplayName("结果行：字段含逗号时加引号")
    void escapesCommaInRow() {
        String row = E1Metrics.row(3, "甲,乙", "错字/缩写", 42,
                Map.of(SearchMode.KEYWORD, 2, SearchMode.SEMANTIC, 0, SearchMode.HYBRID, -1));
        assertThat(row).isEqualTo("3,\"甲,乙\",错字/缩写,42,2,0,-1");
    }
}

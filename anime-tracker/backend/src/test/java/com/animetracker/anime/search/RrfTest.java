package com.animetracker.anime.search;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RRF 融合的规则测试.
 *
 * <p>这一层是纯函数，是混合检索里最该被钉死的部分 —— 它一错，
 * "混合比单路好"这个结论就整个站不住。
 */
class RrfTest {

    @Test
    @DisplayName("两路都出现的条目：分数相加，且记下两路来源")
    void boostsItemsFoundByBothPaths() {
        Map<String, List<Integer>> ranked = new LinkedHashMap<>();
        ranked.put("vector", List.of(10, 20));
        ranked.put("sql", List.of(20, 30));

        List<Rrf.Fused> out = Rrf.fuse(ranked, 60, 10);

        // 20 在两路里各自第 2 / 第 1 名：1/62 + 1/61 ≈ 0.0325
        assertThat(out.get(0).subjectId()).isEqualTo(20);
        assertThat(out.get(0).score()).isCloseTo(1.0 / 62 + 1.0 / 61, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(out.get(0).matchedBy()).containsExactlyInAnyOrder("vector", "sql");
    }

    @Test
    @DisplayName("同一路里重复出现的 id：累加（上游返回重复行时不至于把分数丢掉）")
    void accumulatesDuplicatesWithinOneList() {
        Map<String, List<Integer>> ranked = new LinkedHashMap<>();
        ranked.put("a", List.of(1));
        ranked.put("b", List.of(2, 2));

        List<Rrf.Fused> out = Rrf.fuse(ranked, 60, 10);

        assertThat(out.get(0).subjectId()).isEqualTo(2);
        assertThat(out.get(0).score()).isCloseTo(1.0 / 61 + 1.0 / 62,
                org.assertj.core.data.Offset.offset(1e-9));
        assertThat(out.get(0).matchedBy()).containsExactly("b");
    }

    @Test
    @DisplayName("并列：按 id 升序，保证可复现")
    void tiesBreakById() {
        Map<String, List<Integer>> ranked = new LinkedHashMap<>();
        ranked.put("x", List.of(5, 3));

        List<Rrf.Fused> out = Rrf.fuse(ranked, 60, 10);

        assertThat(out).extracting(Rrf.Fused::subjectId).containsExactly(5, 3);
        // 5 和 3 名次不同，先验证真正并列的情形：两个不同路径的第 1 名
        Map<String, List<Integer>> tie = new LinkedHashMap<>();
        tie.put("a", List.of(9));
        tie.put("b", List.of(7));
        assertThat(Rrf.fuse(tie, 60, 10))
                .extracting(Rrf.Fused::subjectId)
                .containsExactly(7, 9);
    }

    @Test
    @DisplayName("limit 生效；空列表不炸")
    void respectsLimitAndEmpty() {
        Map<String, List<Integer>> ranked = new LinkedHashMap<>();
        ranked.put("v", List.of(1, 2, 3));

        assertThat(Rrf.fuse(ranked, 60, 2)).hasSize(2);
        assertThat(Rrf.fuse(Map.of(), 60, 2)).isEmpty();
    }

    @Test
    @DisplayName("加权：keyword 第 1 的 2 倍权重能压过 vector 第 1")
    void weightsBreakTheTie() {
        Map<String, List<Integer>> ranked = new LinkedHashMap<>();
        ranked.put("keyword", List.of(1));
        ranked.put("vector", List.of(2));

        // 等权时两者同分，按 id 升序 → 1 在前
        assertThat(Rrf.fuse(ranked, 60, 10))
                .extracting(Rrf.Fused::subjectId).containsExactly(1, 2);

        // vector 权重 2：2 在前
        assertThat(Rrf.fuse(ranked, 60, 10, Map.of("vector", 2.0)))
                .extracting(Rrf.Fused::subjectId).containsExactly(2, 1);
    }

    @Test
    @DisplayName("k 越小，第一名越强势（同一条 id 在两路都第一时领先更多）")
    void kControlsSharpness() {
        Map<String, List<Integer>> ranked = new LinkedHashMap<>();
        ranked.put("a", List.of(1, 2));
        ranked.put("b", List.of(1));

        List<Rrf.Fused> smallK = Rrf.fuse(ranked, 1, 10);
        List<Rrf.Fused> largeK = Rrf.fuse(ranked, 1000, 10);
        double gapSmallK = smallK.get(0).score() - smallK.get(1).score();
        double gapLargeK = largeK.get(0).score() - largeK.get(1).score();

        assertThat(gapSmallK).isGreaterThan(gapLargeK);
    }
}

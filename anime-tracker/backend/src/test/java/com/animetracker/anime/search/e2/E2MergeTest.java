package com.animetracker.anime.search.e2;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 判定池的合并规则.
 *
 * <p>它是"三种方式能不能在同一张表上比较"的前提：同一个条目只能出现一次，
 * 但三个名次都要保留 —— 否则汇总时算不出某一方式单独的精确率。
 */
class E2MergeTest {

    @Test
    @DisplayName("去重并保留三个排名")
    void mergesAndKeepsRanks() {
        List<E2Merge.Candidate> pool = E2Merge.merge(
                List.of(10, 20),
                List.of(20, 30),
                List.of(30, 10));

        assertThat(pool).hasSize(3);
        E2Merge.Candidate c20 = pool.stream().filter(c -> c.subjectId() == 20).findFirst().orElseThrow();
        assertThat(c20.tagRank()).isEqualTo(2);
        assertThat(c20.semanticRank()).isEqualTo(1);
        assertThat(c20.hybridRank()).isZero();
    }

    @Test
    @DisplayName("排序：先按最好名次，再按 id")
    void sortsByBestRankThenId() {
        List<E2Merge.Candidate> pool = E2Merge.merge(
                List.of(9),
                List.of(7, 5),
                List.of());

        // 7 与 9 最好名次都是 1 → 按 id；5 是第 2 名
        assertThat(pool).extracting(E2Merge.Candidate::subjectId).containsExactly(7, 9, 5);
    }

    @Test
    @DisplayName("空输入：返回空池")
    void handlesEmpty() {
        assertThat(E2Merge.merge(List.of(), List.of(), List.of())).isEmpty();
        assertThat(E2Merge.merge(null, null, null)).isEmpty();
    }
}

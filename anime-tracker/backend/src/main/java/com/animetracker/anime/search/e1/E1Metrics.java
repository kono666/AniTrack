package com.animetracker.anime.search.e1;

import com.animetracker.anime.search.SearchHit;
import com.animetracker.anime.search.SearchMode;
import com.animetracker.anime.search.SearchOutcome;

import java.util.List;
import java.util.Map;

/**
 * E1 的指标计算（纯函数）.
 *
 * <p>口径写死在这里，是为了让"这一批结果"和"以后那一批结果"永远按同一个定义算：
 * <ul>
 *   <li><b>rank</b>：目标 subjectId 在返回列表里第一次出现的位置（1 开始），没出现记 0；</li>
 *   <li><b>Hit@1</b>：rank == 1；</li>
 *   <li><b>Recall@5 / @10</b>：rank ∈ [1,5] / [1,10]；</li>
 *   <li><b>MRR</b>：rank &gt; 0 时记 1/rank，否则 0。</li>
 * </ul>
 *
 * <p>只看 subjectId，不看标题字符串 —— 同一部作品可能返回不同语言的名字，
 * 只要 id 对就算对。季数题按条目判：返回第一季算错。
 */
public final class E1Metrics {

    private E1Metrics() {
    }

    /** 目标在结果里的名次（1 开始），没出现为 0 */
    public static int rank(SearchOutcome outcome, int targetId) {
        List<SearchHit> hits = outcome.hits();
        for (int i = 0; i < hits.size(); i++) {
            if (hits.get(i).subjectId() == targetId) {
                return i + 1;
            }
        }
        return 0;
    }

    /** 一个 mode 在全部题目上的汇总 */
    public record Summary(SearchMode mode, int n, double hit1, double recall5, double recall10,
                          double mrr, double avgMs, int degraded) {

        public String line() {
            return String.format("%-8s n=%d  Hit@1=%.3f  Recall@5=%.3f  Recall@10=%.3f  MRR=%.3f  avg=%dms  降级=%d",
                    mode, n, hit1, recall5, recall10, mrr, Math.round(avgMs), degraded);
        }
    }

    /**
     * @param ranks   每道题的名次（0 表示没召回）
     * @param elapsed 每道题的耗时（毫秒），与 ranks 一一对应
     */
    public static Summary summarize(SearchMode mode, List<Integer> ranks, List<Long> elapsed, int degraded) {
        int n = ranks.size();
        if (n == 0) {
            return new Summary(mode, 0, 0, 0, 0, 0, 0, degraded);
        }
        int hit1 = 0;
        int r5 = 0;
        int r10 = 0;
        double mrr = 0;
        for (int r : ranks) {
            if (r == 1) {
                hit1++;
            }
            if (r >= 1 && r <= 5) {
                r5++;
            }
            if (r >= 1 && r <= 10) {
                r10++;
            }
            if (r > 0) {
                mrr += 1.0 / r;
            }
        }
        double avgMs = elapsed.stream().mapToLong(Long::longValue).average().orElse(0);
        return new Summary(mode, n,
                (double) hit1 / n, (double) r5 / n, (double) r10 / n, mrr / n, avgMs, degraded);
    }

    /** 供结果 CSV 用：一行一道题的各 mode 名次 */
    public static String row(int no, String text, String type, int targetId, Map<SearchMode, Integer> ranks) {
        return String.format("%d,%s,%s,%d,%d,%d,%d",
                no, escape(text), escape(type), targetId,
                ranks.getOrDefault(SearchMode.KEYWORD, -1),
                ranks.getOrDefault(SearchMode.SEMANTIC, -1),
                ranks.getOrDefault(SearchMode.HYBRID, -1));
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.contains(",") || s.contains("\"") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}

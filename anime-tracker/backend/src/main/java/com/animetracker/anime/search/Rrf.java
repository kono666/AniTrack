package com.animetracker.anime.search;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 倒数排名融合（Reciprocal Rank Fusion）.
 *
 * <p>为什么不用加权求和：SQL 的相关度、余弦相似度、BM25 分数是三套完全不同的量纲，
 * 直接加起来等于让"某个路径的分数尺度"偷偷决定结果。RRF 只看**名次**：
 * {@code score = Σ 1/(k + rank)}，rank 从 1 开始，k 取 60（原论文的默认值）。
 *
 * <p>k 的作用是压平"第一名"的相对优势：k 太小，某一路的第一名会一票定音；
 * k 太大，所有名次的得分趋同，等于只数"出现了几次"。
 *
 * <p>并列时按 subjectId 升序，保证同一批输入每次跑出来的顺序完全一致 ——
 * 实验要可复现，排序就不能依赖 HashMap 的遍历顺序。
 */
public final class Rrf {

    /** 原论文默认值，也是业界常见取值 */
    public static final int DEFAULT_K = 60;

    private Rrf() {
    }

    /** 融合后的单条结果 */
    public record Fused(int subjectId, double score, Set<String> matchedBy) {
    }

    /**
     * @param ranked 路径名 → 该路径的有序 id 列表（越靠前越相关）
     * @param k      见类注释，一般用 {@link #DEFAULT_K}
     * @param limit  最多返回多少条，&lt;=0 表示不限
     */
    public static List<Fused> fuse(Map<String, List<Integer>> ranked, int k, int limit) {
        return fuse(ranked, k, limit, Map.of());
    }

    /**
     * 带权重的版本：{@code score = Σ weight(path) / (k + rank)}.
     *
     * <p>为什么需要权重：等权时「keyword 第 1」与「vector 第 1」同分（都是 1/(k+1)），
     * 并列只能按 id 决定顺序 —— 实测会把精确命中的条目标挤到第 2（见 E1 #2/#24/#30/#40）。
     * 权重让"字面命中"比"向量猜的第一名"更值钱，同时保留向量补召回的作用。
     *
     * @param weights 路径名 → 权重，缺省为 1.0
     */
    public static List<Fused> fuse(Map<String, List<Integer>> ranked, int k, int limit,
                                   Map<String, Double> weights) {
        // 用 TreeMap 只是为了让遍历顺序稳定（按 id）；真正的排序在最后做
        Map<Integer, Double> scores = new TreeMap<>();
        Map<Integer, Set<String>> sources = new TreeMap<>();

        for (Map.Entry<String, List<Integer>> e : ranked.entrySet()) {
            List<Integer> ids = e.getValue();
            if (ids == null) {
                continue;
            }
            double weight = weights.getOrDefault(e.getKey(), 1.0);
            for (int i = 0; i < ids.size(); i++) {
                Integer id = ids.get(i);
                if (id == null) {
                    continue;
                }
                scores.merge(id, weight / (k + i + 1), Double::sum);
                sources.computeIfAbsent(id, x -> new LinkedHashSet<>()).add(e.getKey());
            }
        }

        List<Fused> out = new ArrayList<>(scores.size());
        for (Map.Entry<Integer, Double> e : scores.entrySet()) {
            out.add(new Fused(e.getKey(), e.getValue(), sources.get(e.getKey())));
        }
        out.sort((a, b) -> {
            int c = Double.compare(b.score(), a.score());
            return c != 0 ? c : Integer.compare(a.subjectId(), b.subjectId());
        });
        return limit > 0 && out.size() > limit ? out.subList(0, limit) : out;
    }
}

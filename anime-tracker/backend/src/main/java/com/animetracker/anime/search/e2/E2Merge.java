package com.animetracker.anime.search.e2;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把三种方式的候选合并成一张判定池.
 *
 * <p>为什么不是三条各判一遍：同一个条目常常同时出现在两种方式的前 5 里，
 * 分开判等于让人对同一部作品判两次 —— 既费时间，两次判定还可能不一致。
 * 合并后每个条目只有一条判定，但保留三个排名列，汇总时任何一种方式都能从这张表里算出来。
 *
 * <p>排序：先按"在任一方式里的最好名次"，再按 id —— 让最有可能相关的排在最前，
 * 判定的人先看到有信息量的候选。
 */
public final class E2Merge {

    /** 三个排名，0 表示没有出现在该方式的前 N 里 */
    public record Candidate(int subjectId, int tagRank, int semanticRank, int hybridRank) {

        public int bestRank() {
            int best = Integer.MAX_VALUE;
            for (int r : new int[]{tagRank, semanticRank, hybridRank}) {
                if (r > 0 && r < best) {
                    best = r;
                }
            }
            return best == Integer.MAX_VALUE ? Integer.MAX_VALUE : best;
        }
    }

    private E2Merge() {
    }

    public static List<Candidate> merge(List<Integer> tag, List<Integer> semantic, List<Integer> hybrid) {
        Map<Integer, int[]> ranks = new LinkedHashMap<>();
        fill(ranks, tag, 0);
        fill(ranks, semantic, 1);
        fill(ranks, hybrid, 2);

        List<Candidate> out = new ArrayList<>(ranks.size());
        for (Map.Entry<Integer, int[]> e : ranks.entrySet()) {
            int[] r = e.getValue();
            out.add(new Candidate(e.getKey(), r[0], r[1], r[2]));
        }
        out.sort((a, b) -> {
            int c = Integer.compare(a.bestRank(), b.bestRank());
            return c != 0 ? c : Integer.compare(a.subjectId(), b.subjectId());
        });
        return out;
    }

    private static void fill(Map<Integer, int[]> ranks, List<Integer> ids, int slot) {
        if (ids == null) {
            return;
        }
        for (int i = 0; i < ids.size(); i++) {
            Integer id = ids.get(i);
            if (id == null) {
                continue;
            }
            ranks.computeIfAbsent(id, x -> new int[3])[slot] = i + 1;
        }
    }
}

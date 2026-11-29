package com.animetracker.anime.search;

import java.util.Set;

/**
 * 一条检索结果.
 *
 * @param subjectId 条目标题 id（答案就是它，不是标题字符串）
 * @param title     日文原名
 * @param titleCn   中文名，可能为 null
 * @param score     RRF 融合分。**不同 mode 之间不可直接比大小**（KEYWORD 只有一路，
 *                  分数天然比 HYBRID 小），只用于同一 mode 内排序
 * @param similarity 向量相似度（1-余弦距离），不在向量结果里时为 null。
 *                   留着它是为了 E2 调阈值时有据可查
 * @param matchedBy 这条结果被哪几路召回（keyword / vector），用于错误归因
 */
public record SearchHit(int subjectId, String title, String titleCn,
                        double score, Double similarity, Set<String> matchedBy) {
}

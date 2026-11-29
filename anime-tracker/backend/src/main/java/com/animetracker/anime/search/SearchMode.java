package com.animetracker.anime.search;

/**
 * 检索方式.
 *
 * <p>三种模式是 E1 的三组对照：KEYWORD 是现有产品的行为，SEMANTIC 是纯向量，
 * HYBRID 是两者用 RRF 融合。批跑时三种各跑一遍，同一个查询集、同一份数据。
 */
public enum SearchMode {

    /** 只在标题/中文名/别名里做包含匹配（现有产品的字面检索） */
    KEYWORD,

    /** 只走向量召回 */
    SEMANTIC,

    /** 关键词 + 向量，RRF 融合 */
    HYBRID
}

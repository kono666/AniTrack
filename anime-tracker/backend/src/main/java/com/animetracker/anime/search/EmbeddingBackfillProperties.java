package com.animetracker.anime.search;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 向量回填的开关与规模.
 *
 * <p>它和 {@link com.animetracker.common.config.SemanticSearchProperties} 分开，是因为
 * 两者的生命周期不同：搜索配置是长期在跑的，回填是一次性的（全量跑完就该关掉）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "anitrack.search.embedding-backfill")
public class EmbeddingBackfillProperties {

    /** 打开后应用启动时执行一次回填，跑完继续正常服务（不会退出） */
    private boolean enabled = false;

    /**
     * 只处理多少条，0 表示全部.
     *
     * <p>大于 0 时按**评分人数从多到少**挑 —— 第一次验证召回应该用热门条目，
     * 而不是 id 最小的一百条（那批多半是上古冷门番，验证不出什么）。
     * 等于 0 时按 id 升序分页，稳定且可续跑。
     */
    private int limit = 0;

    /** 每页从库里读多少行（与 embedding 的批量大小无关） */
    private int pageSize = 200;
}

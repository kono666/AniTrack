package com.animetracker.common.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 语义检索配置.
 *
 * <p>默认关闭。原因写在 application.yml 那一段：dev 用 H2，没有 pgvector，
 * 也没有 anime_embedding 表 —— 打开只会让助手反复调用一个永远失败的工具。
 *
 * <p>密钥只从环境变量 EMBEDDING_API_KEY 读取，不写进代码库。
 */
@Data
@Component
@ConfigurationProperties(prefix = "anitrack.search.semantic")
public class SemanticSearchProperties {

    /** 总开关。关闭时工具不注册、编码脚本不启动 */
    private boolean enabled = false;

    /** embedding 接口的基础地址（不含 /embeddings） */
    private String baseUrl = "https://api.siliconflow.cn/v1";

    /** 密钥, 由环境变量注入 */
    private String apiKey = "";

    /** 模型名. 换模型必须同时改 dimensions 并重建整张表 */
    private String model = "BAAI/bge-m3";

    /** 向量维度, 必须与迁移脚本里的 vector(1024) 一致 */
    private int dimensions = 1024;

    /** 向量召回的候选数. 后面还会被 RRF 融合与截断, 这里只管"取回多少" */
    private int topK = 50;

    /** 一次请求编多少条. 太大容易触发上游单请求上限, 太小往返次数多 */
    private int batchSize = 16;

    /** 连接超时(毫秒) */
    private int connectTimeout = 3_000;

    /**
     * 读超时(毫秒).
     *
     * <p>与 Bangumi(20s)、LLM(90s) 都不是一回事：一次批量编码正常是亚秒级，
     * 20s 是"上游挂了"的判定线。再长就是把故障时长搬成自己的故障时长。
     */
    private int readTimeout = 20_000;

    /** 融合策略（只影响 HYBRID） */
    private Fusion fusion = new Fusion();

    /**
     * 融合的两个旋钮.
     *
     * <p>这两个值都有实测支撑（E1，50 题）：
     * <ul>
     *   <li>{@code exactFirst} 默认开：Hit@1 从 0.840 提到 0.900，MRR 0.897 → 0.927；
     *       关掉就是"改进前"的行为，用来复现历史结果；</li>
     *   <li>{@code keywordWeight} 保持 1.0：单独调到 1.5 只到 0.880，
     *       与精确置顶叠加也没有额外收益。</li>
     * </ul>
     */
    @Data
    public static class Fusion {

        /**
         * 关键词路径在 RRF 里的权重.
         *
         * <p>1.0 是等权：keyword 第 1 与 vector 第 1 同分，并列按 id 排序 ——
         * 这会把精确命中的条目挤到第 2（E1 实测 4 题，#2/#24/#30/#40），
         * 所以有了下面那个更直接的规则。
         */
        private double keywordWeight = 1.0;

        /**
         * 精确命中置顶：query 与标题/中文名/别名完全相等时，把该条目排到最前.
         *
         * <p>只作用于 HYBRID。KEYWORD 是产品现有行为的基线，不能被这条规则改写，
         * 否则对照就没有意义了。
         */
        private boolean exactFirst = true;
    }
}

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
}

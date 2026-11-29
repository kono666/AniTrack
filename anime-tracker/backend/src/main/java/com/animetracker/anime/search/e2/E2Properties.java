package com.animetracker.anime.search.e2;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * E2 跑批的开关与路径.
 *
 * <p>查询集在仓库外（`毕设文件夹/E2-query集-v0.csv`），所以路径必须可配。
 */
@Data
@Component
@ConfigurationProperties(prefix = "anitrack.search.e2")
public class E2Properties {

    /** 打开后应用启动时跑一次 E2，输出待判定表 */
    private boolean enabled = false;

    /** 查询集 CSV 的绝对路径 */
    private String csvPath = "";

    /** 待判定表写到哪里；留空则写在查询集同目录的 e2-判定表.csv */
    private String outPath = "";

    /** 每种方式取前多少条进判定池 */
    private int limit = 5;
}

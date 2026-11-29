package com.animetracker.anime.search.e1;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * E1 跑批的开关与路径.
 *
 * <p>查询集放在仓库外（`毕设文件夹/E1-query集-v0.csv`），所以路径必须可配 ——
 * 不要把任何人的桌面路径写进代码。
 */
@Data
@Component
@ConfigurationProperties(prefix = "anitrack.search.e1")
public class E1Properties {

    /** 打开后应用启动时跑一次 E1（三种模式各一遍），跑完打印汇总并写结果 CSV */
    private boolean enabled = false;

    /** 查询集 CSV 的绝对路径 */
    private String csvPath = "";

    /** 逐题结果写到哪里；留空则写在查询集同目录的 e1-results.csv */
    private String outPath = "";

    /** 每条查询取前多少条来算 Recall（Hit@1 与 MRR 不受影响） */
    private int limit = 10;
}

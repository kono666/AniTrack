package com.animetracker.anime.search.e1;

import com.animetracker.anime.search.SearchMode;
import com.animetracker.anime.search.SearchOutcome;
import com.animetracker.anime.search.SearchService;
import com.animetracker.anime.search.SearchUnavailableException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * E1 跑批：读查询集 → 三种检索各跑一遍 → 算 Hit@1 / Recall@k / MRR → 写逐题结果.
 *
 * <p>为什么是启动时跑一次的后台任务，而不是一个 HTTP 接口：跑批需要可复现，
 * 而"接口 + 手工点"的组合会引入版本、参数、顺序三类不确定性；日志与结果文件
 * 也跟着这一次运行固定下来。
 *
 * <p>三种模式各自独立跑。某一模式整体不可用（例如没配 key）时**只跳过这一列**，
 * 另外两列照常出数 —— 半张表也比没有强，而且日志会写清哪一列缺席、为什么。
 */
@Component
@ConditionalOnProperty(name = "anitrack.search.e1.enabled", havingValue = "true")
public class E1HarnessRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(E1HarnessRunner.class);

    private final SearchService searchService;
    private final E1Properties props;

    private volatile Thread worker;

    public E1HarnessRunner(SearchService searchService, E1Properties props) {
        this.searchService = searchService;
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (props.getCsvPath() == null || props.getCsvPath().isBlank()) {
            log.error("[E1] 已打开跑批，但没有配置 anitrack.search.e1.csv-path");
            return;
        }
        Thread t = new Thread(this::runBatch, "e1-harness");
        t.setDaemon(true);
        worker = t;
        t.start();
        log.info("[E1] 跑批已在后台启动: {}", props.getCsvPath());
    }

    @PreDestroy
    public void stop() {
        Thread t = worker;
        if (t != null) {
            t.interrupt();
        }
    }

    private void runBatch() {
        long start = System.currentTimeMillis();
        Path csv = Path.of(props.getCsvPath());
        List<E1QuerySet.Query> queries;
        try {
            queries = E1QuerySet.load(csv);
        } catch (IOException | RuntimeException e) {
            log.error("[E1] 读取查询集失败: {}", e.getMessage(), e);
            return;
        }
        log.info("[E1] 共 {} 道题, 三种模式各跑一遍, limit={}", queries.size(), props.getLimit());

        Map<SearchMode, List<Integer>> ranks = new EnumMap<>(SearchMode.class);
        Map<SearchMode, List<Long>> times = new EnumMap<>(SearchMode.class);
        Map<SearchMode, Integer> degraded = new EnumMap<>(SearchMode.class);
        List<Map<SearchMode, Integer>> perQuery = new ArrayList<>();
        for (SearchMode m : SearchMode.values()) {
            ranks.put(m, new ArrayList<>());
            times.put(m, new ArrayList<>());
            degraded.put(m, 0);
        }
        // 某一模式整体不可用后就不再尝试，避免把同一个错误打印 50 次
        Map<SearchMode, String> unavailable = new EnumMap<>(SearchMode.class);

        for (E1QuerySet.Query q : queries) {
            Map<SearchMode, Integer> row = new EnumMap<>(SearchMode.class);
            for (SearchMode mode : SearchMode.values()) {
                if (unavailable.containsKey(mode)) {
                    row.put(mode, -1);
                    continue;
                }
                try {
                    SearchOutcome o = searchService.search(q.text(), mode, props.getLimit());
                    if (o.degraded()) {
                        degraded.merge(mode, 1, Integer::sum);
                    }
                    row.put(mode, E1Metrics.rank(o, q.targetId()));
                    ranks.get(mode).add(row.get(mode));
                    times.get(mode).add(o.elapsedMs());
                } catch (SearchUnavailableException e) {
                    unavailable.put(mode, e.getMessage());
                    row.put(mode, -1);
                    log.warn("[E1] {} 模式不可用，整列跳过: {}", mode, e.getMessage());
                }
            }
            perQuery.add(row);
        }

        log.info("[E1] ================= 汇总 =================");
        List<String> summaryLines = new ArrayList<>();
        for (SearchMode mode : SearchMode.values()) {
            if (unavailable.containsKey(mode)) {
                summaryLines.add(mode + "  不可用: " + unavailable.get(mode));
                continue;
            }
            E1Metrics.Summary s = E1Metrics.summarize(mode, ranks.get(mode), times.get(mode),
                    degraded.getOrDefault(mode, 0));
            summaryLines.add(s.line());
            log.info("[E1] {}", s.line());
        }
        long seconds = (System.currentTimeMillis() - start) / 1000;
        log.info("[E1] 结束: {} 道题 × 3 模式, 用时 {}s", queries.size(), seconds);

        writeResults(csv, queries, perQuery, summaryLines);
    }

    private void writeResults(Path csv, List<E1QuerySet.Query> queries,
                              List<Map<SearchMode, Integer>> perQuery, List<String> summaryLines) {
        Path out = props.getOutPath() == null || props.getOutPath().isBlank()
                ? csv.resolveSibling("e1-results.csv")
                : Path.of(props.getOutPath());
        List<String> lines = new ArrayList<>();
        lines.add("序号,查询词,查询类型,目标id,keyword排名,vector排名,hybrid排名");
        for (int i = 0; i < queries.size(); i++) {
            E1QuerySet.Query q = queries.get(i);
            lines.add(E1Metrics.row(q.no(), q.text(), q.type(), q.targetId(), perQuery.get(i)));
        }
        lines.add("");
        lines.add("# 汇总（-1 = 该模式未跑；0 = 没召回；n = 第 n 名）");
        lines.addAll(summaryLines);
        try {
            // 带 BOM：结果要直接用 Excel 打开看
            Files.writeString(out, "﻿" + String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
            log.info("[E1] 逐题结果已写入: {}", out.toAbsolutePath());
        } catch (IOException e) {
            log.error("[E1] 写结果失败: {}", e.getMessage(), e);
        }
    }
}

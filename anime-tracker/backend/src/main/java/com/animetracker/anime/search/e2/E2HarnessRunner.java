package com.animetracker.anime.search.e2;

import com.animetracker.anime.domain.Anime;
import com.animetracker.anime.repository.AnimeRepository;
import com.animetracker.anime.search.SearchHit;
import com.animetracker.anime.search.SearchMode;
import com.animetracker.anime.search.SearchOutcome;
import com.animetracker.anime.search.SearchService;
import com.animetracker.anime.service.AnimeService;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * E2 跑批：三种方式各取前 N，合并成判定池，输出一张待人工判定的表.
 *
 * <p>为什么输出 CSV 而不是直接在程序里算指标：E2 的相关性只能人工判，
 * 程序算不了；把判定池铺成一张表，判定的人只需要在某一行后面写一个符号。
 *
 * <p>标签基线走 {@link AnimeService#getFilteredPage} 的 {@code sort=rating} ——
 * 那是产品的"加权评分"序，比按播出日倒序强得多。基线弱的话，语义赢它没有意义。
 *
 * <p>查询里「拟定标签」为「（无）」时只跑语义与混合：这条题在标签体系里没有答案，
 * 强行给一个近似标签会把"标签做不到"这件事掩盖掉。
 */
@Component
@ConditionalOnProperty(name = "anitrack.search.e2.enabled", havingValue = "true")
public class E2HarnessRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(E2HarnessRunner.class);
    private static final int SUMMARY_CHARS = 200;

    private final SearchService searchService;
    private final AnimeService animeService;
    private final AnimeRepository animeRepository;
    private final E2Properties props;

    private volatile Thread worker;

    public E2HarnessRunner(SearchService searchService, AnimeService animeService,
                           AnimeRepository animeRepository, E2Properties props) {
        this.searchService = searchService;
        this.animeService = animeService;
        this.animeRepository = animeRepository;
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (props.getCsvPath() == null || props.getCsvPath().isBlank()) {
            log.error("[E2] 已打开跑批，但没有配置 anitrack.search.e2.csv-path");
            return;
        }
        Thread t = new Thread(this::runBatch, "e2-harness");
        t.setDaemon(true);
        worker = t;
        t.start();
        log.info("[E2] 跑批已在后台启动: {}", props.getCsvPath());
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
        List<E2QuerySet.Query> queries;
        try {
            queries = E2QuerySet.load(csv);
        } catch (IOException | RuntimeException e) {
            log.error("[E2] 读取查询集失败: {}", e.getMessage(), e);
            return;
        }
        log.info("[E2] 共 {} 道题，三种方式各取前 {}", queries.size(), props.getLimit());

        List<String> rows = new ArrayList<>();
        rows.add("序号,查询词,查询类型,候选subject_id,日文名,中文名,标签,简介摘要,标签排名,语义排名,混合排名,判定,备注");

        int noTag = 0;
        int totalCandidates = 0;
        int tagContributed = 0;
        int semContributed = 0;
        int hybContributed = 0;

        for (E2QuerySet.Query q : queries) {
            try {
                List<Integer> tagIds = q.hasTag() ? tagTop(q.tag()) : List.of();
                if (!q.hasTag()) {
                    noTag++;
                }
                SearchOutcome sem = searchService.search(q.text(), SearchMode.SEMANTIC, props.getLimit());
                SearchOutcome hyb = searchService.search(q.text(), SearchMode.HYBRID, props.getLimit());

                List<E2Merge.Candidate> pool = E2Merge.merge(tagIds, ids(sem), ids(hyb));
                totalCandidates += pool.size();
                tagContributed += pool.stream().filter(c -> c.tagRank() > 0).count();
                semContributed += pool.stream().filter(c -> c.semanticRank() > 0).count();
                hybContributed += pool.stream().filter(c -> c.hybridRank() > 0).count();

                List<Integer> ids = pool.stream().map(E2Merge.Candidate::subjectId).toList();
                Map<Integer, Anime> byId = animeRepository.findAllById(ids).stream()
                        .collect(Collectors.toMap(Anime::getId, Function.identity(), (a, b) -> a));

                for (E2Merge.Candidate c : pool) {
                    Anime a = byId.get(c.subjectId());
                    rows.add(row(q, c, a));
                }
                log.info("[E2] #{} {} -> 判定池 {} 条（标签 {} / 语义 {} / 混合 {}）",
                        q.no(), q.text(), pool.size(),
                        pool.stream().filter(c -> c.tagRank() > 0).count(),
                        pool.stream().filter(c -> c.semanticRank() > 0).count(),
                        pool.stream().filter(c -> c.hybridRank() > 0).count());
            } catch (RuntimeException e) {
                log.error("[E2] #{} 失败: {}", q.no(), e.getMessage(), e);
            }
        }

        write(csv, rows);
        log.info("[E2] 结束: {} 题（无标签 {}），判定池共 {} 行；贡献 标签 {} / 语义 {} / 混合 {}；用时 {}s",
                queries.size(), noTag, totalCandidates, tagContributed, semContributed, hybContributed,
                (System.currentTimeMillis() - start) / 1000);
    }

    private List<Integer> tagTop(String tag) {
        Map<String, Object> page = animeService.getFilteredPage(null, null, null, tag, "rating", 1,
                props.getLimit());
        Object raw = page.get("list");
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        return list.stream()
                .filter(Anime.class::isInstance)
                .map(a -> ((Anime) a).getId())
                .toList();
    }

    private static List<Integer> ids(SearchOutcome outcome) {
        return outcome.hits().stream().map(SearchHit::subjectId).toList();
    }

    private String row(E2QuerySet.Query q, E2Merge.Candidate c, Anime a) {
        String title = a == null ? "" : nz(a.getTitle());
        String cn = a == null ? "" : nz(a.getTitleCn());
        String tags = a == null ? "" : nz(a.getTags());
        String summary = a == null ? "" : trimSummary(a.getSummary());
        return String.format("%d,%s,%s,%d,%s,%s,%s,%s,%d,%d,%d,,",
                q.no(), esc(q.text()), esc(q.type()), c.subjectId(),
                esc(title), esc(cn), esc(tags), esc(summary),
                c.tagRank(), c.semanticRank(), c.hybridRank());
    }

    private static String trimSummary(String s) {
        if (s == null) {
            return "";
        }
        String one = s.replaceAll("\\s+", " ").trim();
        return one.length() <= SUMMARY_CHARS ? one : one.substring(0, SUMMARY_CHARS) + "…";
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.contains(",") || s.contains("\"") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    private void write(Path csv, List<String> rows) {
        Path out = props.getOutPath() == null || props.getOutPath().isBlank()
                ? csv.resolveSibling("e2-判定表.csv")
                : Path.of(props.getOutPath());
        try {
            // 带 BOM：待判定表要直接用 Excel 打开填
            Files.writeString(out, "﻿" + String.join("\n", rows) + "\n", StandardCharsets.UTF_8);
            log.info("[E2] 待判定表已写入: {}（{} 行）", out.toAbsolutePath(), rows.size() - 1);
        } catch (IOException e) {
            log.error("[E2] 写判定表失败: {}", e.getMessage(), e);
        }
    }
}

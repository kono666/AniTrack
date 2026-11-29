package com.animetracker.anime.search;

import com.animetracker.common.config.SemanticSearchProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 向量回填：读 anime → 拼文本 → 比对 text_hash → 批量编码 → 写 anime_embedding.
 *
 * <p>三条与「回填」这个性质有关的设计：
 * <ul>
 *   <li><b>后台线程、不挡启动</b>：全量约 18 分钟，站点的其它功能不该等它；</li>
 *   <li><b>幂等可续</b>：按 id 升序分页，文本没变（text_hash 相同）就跳过 ——
 *       中断后重跑只会多翻一页；</li>
 *   <li><b>失败不整体中止</b>：一批编码失败只跳过这一批并计入日志。
 *       回填是增量改善，让一次网络抖动毁掉前面几百条是反的。</li>
 * </ul>
 *
 * <p>为什么读 JDBC 列而不是走仓库加载实体：这条路径只需要 4 个字段，
 * 而实体带 20 多列；29k 行全量加载一次会白白占内存，也拖慢分页。
 */
@Component
@ConditionalOnProperty(name = "anitrack.search.embedding-backfill.enabled", havingValue = "true")
public class EmbeddingBackfillRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingBackfillRunner.class);

    private final JdbcTemplate jdbc;
    private final EmbeddingClient client;
    private final VectorIndex index;
    private final SemanticSearchProperties props;
    private final EmbeddingBackfillProperties bp;

    private volatile Thread worker;
    private volatile boolean stopping;

    public EmbeddingBackfillRunner(JdbcTemplate jdbc, EmbeddingClient client, VectorIndex index,
                                   SemanticSearchProperties props, EmbeddingBackfillProperties bp) {
        this.jdbc = jdbc;
        this.client = client;
        this.index = index;
        this.props = props;
        this.bp = bp;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!client.available()) {
            log.warn("[向量回填] 已打开回填, 但语义检索未配置 (缺 api-key 或 enabled=false), 跳过");
            return;
        }
        Thread t = new Thread(this::backfill, "embedding-backfill");
        t.setDaemon(true);
        worker = t;
        t.start();
        log.info("[向量回填] 已在后台启动: limit={} (0=全部), batch={}, 模型={}",
                bp.getLimit(), props.getBatchSize(), props.getModel());
    }

    @PreDestroy
    public void stop() {
        stopping = true;
        Thread t = worker;
        if (t != null) {
            t.interrupt();
            try {
                t.join(TimeUnit.SECONDS.toMillis(10));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void backfill() {
        long start = System.currentTimeMillis();
        int encoded = 0;
        int skipped = 0;
        int failed = 0;
        try {
            if (bp.getLimit() > 0) {
                List<Row> rows = fetch("ORDER BY rating_count DESC NULLS LAST LIMIT ?", bp.getLimit());
                Result r = process(rows);
                encoded += r.encoded;
                skipped += r.skipped;
                failed += r.failed;
            } else {
                int lastId = 0;
                while (!stopping) {
                    List<Row> rows = fetch("WHERE id > ? ORDER BY id LIMIT ?", lastId, bp.getPageSize());
                    if (rows.isEmpty()) {
                        break;
                    }
                    Result r = process(rows);
                    encoded += r.encoded;
                    skipped += r.skipped;
                    failed += r.failed;
                    lastId = rows.get(rows.size() - 1).id();
                    log.info("[向量回填] 进度: id<={}, 已编码 {}, 跳过 {}, 失败 {}",
                            lastId, encoded, skipped, failed);
                }
            }
        } catch (Exception e) {
            log.error("[向量回填] 中止: {}", e.getMessage(), e);
        }
        long seconds = (System.currentTimeMillis() - start) / 1000;
        log.info("[向量回填] 结束: 编码 {} 跳过 {} 失败 {}, 用时 {}s, 索引现有 {} 条",
                encoded, skipped, failed, seconds, safeCount());
    }

    private Result process(List<Row> rows) {
        List<Row> todo = new ArrayList<>(rows.size());
        int skipped = 0;
        for (Row row : rows) {
            String text = AnimeEmbeddingText.build(row.title(), row.titleCn(), row.aliases(), row.summary());
            String hash = AnimeEmbeddingText.hash(text);
            if (index.isFresh(row.id(), hash, props.getModel())) {
                skipped++;
                continue;
            }
            todo.add(new Row(row.id(), row.title(), row.titleCn(), row.aliases(), row.summary(), text, hash));
        }
        if (todo.isEmpty()) {
            return new Result(0, skipped, 0);
        }

        int encoded = 0;
        int failed = 0;
        int batch = Math.max(1, props.getBatchSize());
        for (int i = 0; i < todo.size() && !stopping; i += batch) {
            List<Row> chunk = todo.subList(i, Math.min(i + batch, todo.size()));
            try {
                List<float[]> vectors = client.embed(chunk.stream().map(r -> r.text()).toList());
                for (int k = 0; k < chunk.size(); k++) {
                    Row r = chunk.get(k);
                    index.upsert(r.id(), vectors.get(k), props.getModel(), r.hash());
                }
                encoded += chunk.size();
            } catch (Exception e) {
                // 一批失败只跳过这一批：回填是增量改善，不该被一次抖动整体中止
                failed += chunk.size();
                log.warn("[向量回填] 第 {} 批失败 (id {}..{}): {}", i / batch + 1,
                        chunk.get(0).id(), chunk.get(chunk.size() - 1).id(), e.getMessage());
            }
        }
        return new Result(encoded, skipped, failed);
    }

    private List<Row> fetch(String tail, Object... args) {
        Object[] full = new Object[args.length];
        System.arraycopy(args, 0, full, 0, args.length);
        return jdbc.query("SELECT id, title, title_cn, aliases, summary FROM anime " + tail,
                (rs, n) -> new Row(rs.getInt("id"), rs.getString("title"), rs.getString("title_cn"),
                        rs.getString("aliases"), rs.getString("summary"), null, null),
                full);
    }

    private int safeCount() {
        try {
            return index.count();
        } catch (Exception e) {
            return -1;
        }
    }

    private record Result(int encoded, int skipped, int failed) {
    }

    /** 行数据 + 拼好的文本与哈希（后者在读取后填） */
    private record Row(int id, String title, String titleCn, String aliases, String summary,
                       String text, String hash) {
    }
}

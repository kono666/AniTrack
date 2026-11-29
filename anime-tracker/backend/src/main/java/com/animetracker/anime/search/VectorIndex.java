package com.animetracker.anime.search;

import com.animetracker.common.config.SemanticSearchProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 向量索引的读写（pgvector）.
 *
 * <p><b>刻意没有 JPA 实体</b>：{@code anime_embedding} 只在 PostgreSQL 上存在，
 * 而 hibernate 的 {@code ddl-auto=validate} 会拿实体去比对**当前**库的结构 ——
 * dev 的 H2 上没有这张表，建了实体本地直接起不来。所以这里全是 JDBC 原生 SQL。
 *
 * <p>两个 SQL 细节：
 * <ul>
 *   <li>参数用 {@code CAST(? AS vector)}，传的是 "[0.1,0.2,…]" 这样的字面量。
 *       不用 pgvector 的 Java 类型，是为了少一个依赖；1024 个 float 拼一次
 *       的开销在微秒级，可忽略；</li>
 *   <li>排序用 {@code <=>}（余弦距离，越小越像），回来时换算成相似度
 *       {@code 1 - 距离}。索引用的是 {@code vector_cosine_ops}，两者必须一致，
 *       否则索引建了也用不上。</li>
 * </ul>
 */
@Component
public class VectorIndex {

    private final JdbcTemplate jdbc;
    private final SemanticSearchProperties props;

    public VectorIndex(JdbcTemplate jdbc, SemanticSearchProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    /** 这条记录是否已经是最新的（文本没变就不重编码） */
    public boolean isFresh(int subjectId, String textHash, String model) {
        List<String> hashes = jdbc.queryForList(
                "SELECT text_hash FROM anime_embedding WHERE subject_id = ? AND model = ?",
                String.class, subjectId, model);
        return !hashes.isEmpty() && textHash.equals(hashes.get(0));
    }

    /** 写入或更新一条向量 */
    public void upsert(int subjectId, float[] embedding, String model, String textHash) {
        requireDimensions(embedding);
        jdbc.update("""
                INSERT INTO anime_embedding (subject_id, embedding, model, text_hash, updated_at)
                VALUES (?, CAST(? AS vector), ?, ?, now())
                ON CONFLICT (subject_id) DO UPDATE
                   SET embedding = EXCLUDED.embedding,
                       model = EXCLUDED.model,
                       text_hash = EXCLUDED.text_hash,
                       updated_at = now()
                """, subjectId, toLiteral(embedding), model, textHash);
    }

    /**
     * 向量召回：返回 subjectId → 相似度（0~1，越大越像），按相似度降序。
     *
     * <p>{@code hnsw.ef_search} 默认 40。这里不逐次设置：
     * {@code SET LOCAL} 必须在一个事务里才有效，而这个类不该替调用方决定事务边界。
     * 需要调召回率时由批跑脚本在会话级设置（见 SearchService 的注释）。
     */
    public Map<Integer, Double> search(float[] query, int topK) {
        requireDimensions(query);
        String literal = toLiteral(query);
        Map<Integer, Double> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT subject_id, 1 - (embedding <=> CAST(? AS vector)) AS score
                FROM anime_embedding
                ORDER BY embedding <=> CAST(? AS vector)
                LIMIT ?
                """, rs -> {
            out.put(rs.getInt("subject_id"), rs.getDouble("score"));
        }, literal, literal, topK);
        return out;
    }

    /** 已入库的向量条数（索引建没建、全量跑完没有，看这个数） */
    public int count() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM anime_embedding", Integer.class);
        return n == null ? 0 : n;
    }

    /**
     * 维度必须与迁移脚本的 vector(1024) 一致。
     *
     * <p>放在写入前而不是靠数据库报错：PG 的错误信息是
     * "expected 1024 dimensions, not 512"，但不会告诉你是哪一行、用的什么模型 ——
     * 半程发现意味着前面已经写进去一批脏数据。
     */
    private void requireDimensions(float[] vec) {
        if (vec == null || vec.length != props.getDimensions()) {
            int actual = vec == null ? -1 : vec.length;
            throw new IllegalArgumentException(
                    "向量维度不符: 配置 " + props.getDimensions() + ", 实际 " + actual);
        }
    }

    /** float[] → pgvector 的字面量 "[0.1,0.2,…]" */
    static String toLiteral(float[] vec) {
        StringBuilder sb = new StringBuilder(vec.length * 8 + 2);
        sb.append('[');
        for (int i = 0; i < vec.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vec[i]);
        }
        return sb.append(']').toString();
    }
}

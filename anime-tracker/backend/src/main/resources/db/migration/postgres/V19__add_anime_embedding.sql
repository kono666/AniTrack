-- ============================================================
--  语义检索的向量表（仅 PostgreSQL，见 设计-semantic_search工具接口.md）
--
--  为什么是单独一张表，而不是给 anime 加一列：
--    1. H2 开发库没有 vector 类型，加在 anime 上会让两个方言的 schema 从此对不上；
--       独立表可以让 PG 多一张、H2 没有，而 anime 在两边保持一致；
--    2. 换模型或改拼装方式时要整表重建，独立表不碰业务数据；
--    3. 2.9 万行 × 1024 维约 120MB，不该跟着每次查 anime 一起被扫到。
--
--  这一版**不建 JPA 实体**：hibernate 的 ddl-auto=validate 会拿实体去比对
--  当前库的结构，而 dev 的 H2 没有这张表 —— 建了实体，本地直接起不来。
--  读写一律走 JDBC 原生 SQL（见 anime/search/VectorIndex）。
-- ============================================================

-- 容器里的 POSTGRES_USER=anitrack 是超级用户，第一次跑会自动装上扩展；
-- 若换了非超级用户部署，这行会报权限错误 —— 先让管理员执行一次：
--   CREATE EXTENSION vector;
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE anime_embedding (
    -- 与 anime.id 同值。ON DELETE CASCADE：条目没了，向量跟着走，不留孤儿行
    subject_id INTEGER      PRIMARY KEY REFERENCES anime(id) ON DELETE CASCADE,

    -- 1024 是 BGE-M3 的输出维度。换模型必须整表重建 —— 维度是类型的一部分，不是约束
    embedding  vector(1024) NOT NULL,

    -- 生成这条向量的模型名。换模型时据此找出哪些行要重算
    model      VARCHAR(64)  NOT NULL,

    -- 拼装文本的 SHA-256。文本没变就不重新调接口 —— 全量重编码约 18 分钟，
    -- 靠它把日常的增量更新压到几分钟
    text_hash  CHAR(64)     NOT NULL,

    updated_at TIMESTAMP    NOT NULL DEFAULT now()
);

-- HNSW：图索引，召回率与延迟比 IVFFlat 稳；代价是建索引慢、占内存。
-- 2.9 万行这个量级可以接受。参数用默认值（m=16, ef_construction=64），
-- 查询侧的 hnsw.ef_search 在检索时按需设置（见 VectorIndex）。
CREATE INDEX idx_anime_embedding_hnsw
    ON anime_embedding USING hnsw (embedding vector_cosine_ops);

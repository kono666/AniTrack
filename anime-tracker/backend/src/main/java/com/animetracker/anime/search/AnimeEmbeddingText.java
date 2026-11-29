package com.animetracker.anime.search;

import com.animetracker.anime.domain.Anime;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

/**
 * 把一条番剧拼成「送进 embedding 接口的文本」.
 *
 * <p>为什么拼成一段，而不是每个字段一个向量：查询侧的输入永远是一句话，
 * 多向量意味着要在查询时决定"和哪个字段比、怎么加权"，那是另一层调参；
 * 拼成一段则让模型在一个向量里同时看到片名、译名、别名和简介。
 *
 * <p>三个刻意的决定：
 * <ul>
 *   <li><b>字段缺失就整行跳过</b>，不写"暂无"之类的占位——占位词会变成所有
 *       缺字段条目的公共部分，把它们的向量往彼此身上拉；</li>
 *   <li><b>简介截断到 {@value #SUMMARY_LIMIT} 字</b>。平均简介 256 字，但最长有
 *       23 万字（上游脏数据），不截断会一条就撑爆上下文，而且长简介会把
 *       片名的权重稀释掉；</li>
 *   <li><b>别名按逗号拆开再拼</b>，避免 "A,B"C" 这种脏数据原样进去。</li>
 * </ul>
 *
 * <p>{@link #hash(String)} 用来判断"这段文本变没变"：没变就不重新调接口。
 * 全量重编码约 18 分钟，增量靠它把日常更新压到几分钟。
 */
public final class AnimeEmbeddingText {

    /** 简介参与编码的最大字数 */
    public static final int SUMMARY_LIMIT = 500;

    private AnimeEmbeddingText() {
    }

    public static String build(Anime a) {
        return build(a.getTitle(), a.getTitleCn(), a.getAliases(), a.getSummary());
    }

    /**
     * 按字段拼装.
     *
     * <p>单独开这个重载，是因为批跑走的是 JDBC 列（不全量加载实体），
     * 两边必须用**同一份**规则 —— 各写一份，改了一边就会让索引与查询不一致。
     */
    public static String build(String title, String titleCn, String aliases, String summary) {
        List<String> lines = new ArrayList<>(4);
        addIfPresent(lines, title);
        addIfPresent(lines, titleCn);
        addIfPresent(lines, joinAliases(aliases));
        addIfPresent(lines, trimSummary(summary));
        return String.join("\n", lines);
    }

    /** SHA-256，小写十六进制。与迁移脚本里的 CHAR(64) 对应 */
    public static String hash(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 是 JDK 必须提供的算法，走不到这里；真走到说明运行环境被裁剪过
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static void addIfPresent(List<String> lines, String s) {
        if (s != null && !s.isBlank()) {
            lines.add(s.trim());
        }
    }

    /** 逗号分隔的别名 → " / " 连接；空串与多余分隔符都丢掉 */
    private static String joinAliases(String aliases) {
        if (aliases == null || aliases.isBlank()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (String p : aliases.split(",")) {
            String t = p.trim();
            if (!t.isEmpty()) {
                parts.add(t);
            }
        }
        return parts.isEmpty() ? null : String.join(" / ", parts);
    }

    private static String trimSummary(String summary) {
        if (summary == null) {
            return null;
        }
        String s = summary.trim();
        if (s.isEmpty()) {
            return null;
        }
        return s.length() <= SUMMARY_LIMIT ? s : s.substring(0, SUMMARY_LIMIT);
    }
}

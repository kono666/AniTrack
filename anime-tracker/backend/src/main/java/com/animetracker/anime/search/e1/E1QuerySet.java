package com.animetracker.anime.search.e1;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * E1 查询集的读取.
 *
 * <p>文件是 `毕设文件夹/E1-query集-v0.csv`（UTF-8 BOM，8 列）。这里只认四列：
 * 查询词 / 查询语言 / 查询类型 / 目标subject_id —— 其余列是给人看的。
 *
 * <p>自己写一个极小的 CSV 解析而不是引依赖：整个项目只需要读这一份文件，
 * 而且字段里**可能**出现逗号（现在的版本刻意避开了，但以后人工加题不一定记得），
 * 所以按 RFC 4180 支持双引号包裹与 "" 转义。
 */
public final class E1QuerySet {

    /** 一道题 */
    public record Query(int no, String text, String lang, String type, int targetId) {
    }

    private E1QuerySet() {
    }

    public static List<Query> load(Path path) throws IOException {
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("E1 查询集为空: " + path);
        }
        List<String> header = splitCsv(lines.get(0).replace("﻿", ""));
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            col.put(header.get(i).trim(), i);
        }
        // 先把缺的列一次列全：只报第一个的话，改完再跑才发现还缺别的
        List<String> missing = List.of("序号", "查询词", "查询语言", "查询类型", "目标subject_id")
                .stream().filter(n -> !col.containsKey(n)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException(
                    "E1 查询集缺少列: " + missing + "，实际列: " + col.keySet());
        }
        int iNo = col.get("序号");
        int iText = col.get("查询词");
        int iLang = col.get("查询语言");
        int iType = col.get("查询类型");
        int iId = col.get("目标subject_id");

        List<Query> out = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            List<String> f = splitCsv(line);
            out.add(new Query(
                    Integer.parseInt(f.get(iNo).trim()),
                    f.get(iText).trim(),
                    f.get(iLang).trim(),
                    f.get(iType).trim(),
                    Integer.parseInt(f.get(iId).trim())));
        }
        return out;
    }

    /** 最小 RFC 4180：支持双引号包裹、"" 转义、引号内的逗号 */
    static List<String> splitCsv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cur.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out;
    }
}

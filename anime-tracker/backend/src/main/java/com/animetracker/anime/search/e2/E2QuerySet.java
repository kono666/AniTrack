package com.animetracker.anime.search.e2;

import com.animetracker.common.util.CsvLine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * E2 查询集的读取.
 *
 * <p>文件是 `毕设文件夹/E2-query集-v0.csv`（UTF-8 BOM）。只认四列：
 * 查询词 / 查询类型 / 拟定标签 / 序号。
 *
 * <p>「拟定标签」里的「（无）」表示这条题没有对应标签 —— 那不是缺失，是标签体系的
 * 天然缺口，跑批时会**跳过标签基线**，但语义与混合照跑。
 */
public final class E2QuerySet {

    public record Query(int no, String text, String type, String tag) {
        /** 有没有可用的标签基线 */
        public boolean hasTag() {
            return tag != null && !tag.isBlank() && !tag.startsWith("（");
        }
    }

    private E2QuerySet() {
    }

    public static List<Query> load(Path path) throws IOException {
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("E2 查询集为空: " + path);
        }
        List<String> header = CsvLine.split(lines.get(0).replace("﻿", ""));
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            col.put(header.get(i).trim(), i);
        }
        List<String> missing = List.of("序号", "查询词", "查询类型", "拟定标签")
                .stream().filter(n -> !col.containsKey(n)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("E2 查询集缺少列: " + missing + "，实际列: " + col.keySet());
        }

        int iNo = col.get("序号");
        int iText = col.get("查询词");
        int iType = col.get("查询类型");
        int iTag = col.get("拟定标签");

        List<Query> out = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            List<String> f = CsvLine.split(line);
            out.add(new Query(
                    Integer.parseInt(f.get(iNo).trim()),
                    f.get(iText).trim(),
                    f.get(iType).trim(),
                    f.get(iTag).trim()));
        }
        return out;
    }
}

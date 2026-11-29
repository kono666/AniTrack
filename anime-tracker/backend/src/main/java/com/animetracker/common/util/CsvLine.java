package com.animetracker.common.util;

import java.util.ArrayList;
import java.util.List;

/**
 * 一行 CSV 的拆分（最小 RFC 4180）.
 *
 * <p>为什么自己写而不是引依赖：整个项目只读两三个本地 CSV，而且字段里**可能**出现
 * 逗号（查询集的备注列就有），所以需要支持双引号包裹与 "" 转义。
 *
 * <p>E1 与 E2 的读取共用这一份 —— 两套各写一份的话，引号规则迟早会漂移，
 * 而症状是"某一行突然多出一列"，很难定位。
 */
public final class CsvLine {

    private CsvLine() {
    }

    public static List<String> split(String line) {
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

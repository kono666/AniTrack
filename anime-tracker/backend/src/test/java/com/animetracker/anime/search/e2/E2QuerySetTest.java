package com.animetracker.anime.search.e2;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E2 查询集的读取.
 *
 * <p>重点守「（无）」的语义：它不是空字符串，而是"这条题没有标签基线"。
 * 如果被当成普通标签去查，标签基线会返回 0 条，看起来像"标签输了"，实际是它根本没上场。
 */
class E2QuerySetTest {

    @Test
    @DisplayName("（无）表示没有标签基线；普通标签照常读出")
    void parsesNoTagMarker(@TempDir Path dir) throws Exception {
        String csv = "﻿序号,查询词,查询类型,拟定标签,备注\n"
                + "1,\"想找节奏慢、适合睡前看的番\",氛围/节奏,治愈,备注里有逗号\n"
                + "2,时间循环、主角反复经历同一天,主题/设定,（无）,没有对应标签\n";
        Path p = dir.resolve("e2.csv");
        Files.writeString(p, csv, StandardCharsets.UTF_8);

        List<E2QuerySet.Query> qs = E2QuerySet.load(p);

        assertThat(qs).hasSize(2);
        assertThat(qs.get(0).text()).isEqualTo("想找节奏慢、适合睡前看的番");
        assertThat(qs.get(0).hasTag()).isTrue();
        assertThat(qs.get(1).hasTag()).isFalse();
    }
}

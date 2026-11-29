package com.animetracker.anime.search.e1;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 查询集的读取.
 *
 * <p>守两件容易静默出错的事：BOM 必须去掉（否则第一列名变成 "﻿序号"、找不到列），
 * 以及带引号的逗号不能把一行切成多列。
 */
class E1QuerySetTest {

    @Test
    @DisplayName("带 BOM、带引号逗号：正确解析")
    void parsesBomAndQuotedComma(@TempDir Path dir) throws Exception {
        String csv = "﻿序号,查询词,查询语言,查询类型,目标subject_id\n"
                + "1,\"甲, 乙\",中,精确标题,100\n"
                + "2,丙,日,别名,200\n";
        Path p = dir.resolve("q.csv");
        Files.writeString(p, csv, StandardCharsets.UTF_8);

        List<E1QuerySet.Query> qs = E1QuerySet.load(p);

        assertThat(qs).hasSize(2);
        assertThat(qs.get(0).text()).isEqualTo("甲, 乙");
        assertThat(qs.get(0).targetId()).isEqualTo(100);
        assertThat(qs.get(1).type()).isEqualTo("别名");
    }

    @Test
    @DisplayName("缺列：报错并列出实际列名")
    void reportsMissingColumn(@TempDir Path dir) throws Exception {
        Path p = dir.resolve("bad.csv");
        Files.writeString(p, "序号,查询词\n1,甲\n", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> E1QuerySet.load(p))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("目标subject_id");
    }
}

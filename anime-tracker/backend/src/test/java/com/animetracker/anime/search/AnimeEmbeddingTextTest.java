package com.animetracker.anime.search;

import com.animetracker.anime.domain.Anime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 拼装规则测试.
 *
 * <p>这些规则一旦定下来，全库 2.9 万条向量就都按它生成 —— 改一次就要整表重算。
 * 所以每一条都要有用例守着，而不是"看起来对"。
 */
class AnimeEmbeddingTextTest {

    @Test
    @DisplayName("四个字段都有：按 标题/中文名/别名/简介 的顺序各占一行")
    void buildsAllFields() {
        Anime a = Anime.builder()
                .id(1)
                .title("葬送のフリーレン")
                .titleCn("葬送的芙莉莲")
                .aliases("Frieren: Beyond Journey's End,Sousou no Frieren")
                .summary("勇者一行击败魔王之后的故事。")
                .build();

        assertThat(AnimeEmbeddingText.build(a))
                .isEqualTo("葬送のフリーレン\n葬送的芙莉莲\n"
                        + "Frieren: Beyond Journey's End / Sousou no Frieren\n"
                        + "勇者一行击败魔王之后的故事。");
    }

    @Test
    @DisplayName("缺字段：整行跳过，不写占位")
    void skipsMissingFields() {
        Anime a = Anime.builder()
                .id(2)
                .title("テスト")
                .titleCn(null)
                .aliases("")
                .summary("  ")
                .build();

        assertThat(AnimeEmbeddingText.build(a)).isEqualTo("テスト");
    }

    @Test
    @DisplayName("别名：逗号拆开、空段丢掉、用 / 连接")
    void normalizesAliases() {
        Anime a = Anime.builder()
                .id(3)
                .title("T")
                .aliases(" A ,,B,   , C ")
                .build();

        assertThat(AnimeEmbeddingText.build(a)).isEqualTo("T\nA / B / C");
    }

    @Test
    @DisplayName("简介超长：截到 500 字（上游有 23 万字的脏数据）")
    void truncatesLongSummary() {
        String longSummary = "あ".repeat(AnimeEmbeddingText.SUMMARY_LIMIT + 100);
        Anime a = Anime.builder().id(4).title("T").summary(longSummary).build();

        String text = AnimeEmbeddingText.build(a);
        String summaryPart = text.split("\n")[1];
        assertThat(summaryPart).hasSize(AnimeEmbeddingText.SUMMARY_LIMIT);
    }

    @Test
    @DisplayName("哈希：同文本稳定，改一个字就变，且是 64 位十六进制")
    void hashesStably() {
        String h1 = AnimeEmbeddingText.hash("abc");
        String h2 = AnimeEmbeddingText.hash("abc");
        String h3 = AnimeEmbeddingText.hash("abd");

        assertThat(h1).isEqualTo(h2).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(h3).isNotEqualTo(h1);
    }
}

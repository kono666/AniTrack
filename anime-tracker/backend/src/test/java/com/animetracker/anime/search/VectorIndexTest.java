package com.animetracker.anime.search;

import com.animetracker.common.config.SemanticSearchProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 向量索引里不依赖数据库的那部分.
 *
 * <p>JDBC 那几条只能连真 PG 验（H2 没有 vector 类型），所以这里只守两件最容易错、
 * 又完全能在本地验证的事：字面量格式、维度守卫。
 */
class VectorIndexTest {

    private static VectorIndex indexWithDimensions(int dims) {
        SemanticSearchProperties props = new SemanticSearchProperties();
        props.setDimensions(dims);
        // 只测守卫与格式化，不触碰 JdbcTemplate
        return new VectorIndex(null, props);
    }

    @Test
    @DisplayName("float[] → pgvector 字面量")
    void formatsLiteral() {
        assertThat(VectorIndex.toLiteral(new float[]{0.1f, -0.25f, 1f}))
                .isEqualTo("[0.1,-0.25,1.0]");
    }

    @Test
    @DisplayName("维度不符：写入前就拦下，别等 PG 报错")
    void rejectsWrongDimensionsOnUpsert() {
        assertThatThrownBy(() -> indexWithDimensions(4)
                .upsert(1, new float[]{0.1f, 0.2f}, "m", "h"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("维度不符");
    }

    @Test
    @DisplayName("查询向量维度不符：同样拦下")
    void rejectsWrongDimensionsOnSearch() {
        assertThatThrownBy(() -> indexWithDimensions(4).search(new float[]{0.1f}, 10))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

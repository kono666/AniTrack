package com.animetracker.anime.search;

import com.animetracker.common.config.SemanticSearchProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * embedding 客户端的契约测试.
 *
 * <p>这批用例守的是「三类校验」：条数、维度、可用性。它们对应三种真实会发生的故障：
 * 上游静默截断、换模型忘了改配置、dev 环境没配 key。
 *
 * <p>维度用 4 而不是 1024：这里测的是校验逻辑，不是真实的向量长度。
 */
class BgeM3EmbeddingClientTest {

    private static final String BASE = "https://api.example.com/v1";
    private static final String URL = BASE + "/embeddings";

    private MockRestServiceServer server;
    private BgeM3EmbeddingClient client;
    private SemanticSearchProperties props;

    @BeforeEach
    void setUp() {
        props = new SemanticSearchProperties();
        props.setEnabled(true);
        props.setApiKey("test-key");
        props.setBaseUrl(BASE);
        props.setModel("BAAI/bge-m3");
        props.setDimensions(4);

        RestTemplate rt = new RestTemplate();
        server = MockRestServiceServer.bindTo(rt).build();
        client = new BgeM3EmbeddingClient(rt, props);
    }

    @Test
    @DisplayName("正常批量：请求体带 model/input，按 index 排序后返回")
    void embedsBatchInIndexOrder() {
        // 故意把 1 号放在前面，验证我们是按 index 排，而不是相信返回顺序
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-key"))
                .andExpect(jsonPath("$.model").value("BAAI/bge-m3"))
                .andExpect(jsonPath("$.input[0]").value("第一条"))
                .andExpect(jsonPath("$.input[1]").value("第二条"))
                .andRespond(withSuccess("""
                        {"data":[
                          {"index":1,"embedding":[0.1,0.2,0.3,0.4]},
                          {"index":0,"embedding":[0.5,0.6,0.7,0.8]}
                        ]}
                        """, MediaType.APPLICATION_JSON));

        List<float[]> out = client.embed(List.of("第一条", "第二条"));

        assertThat(out).hasSize(2);
        assertThat(out.get(0)).containsExactly(0.5f, 0.6f, 0.7f, 0.8f);
        assertThat(out.get(1)).containsExactly(0.1f, 0.2f, 0.3f, 0.4f);
        server.verify();
    }

    @Test
    @DisplayName("返回条数比请求少：抛不可用，不能错位拼回去")
    void rejectsCountMismatch() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"data":[{"index":0,"embedding":[0.1,0.2,0.3,0.4]}]}
                """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.embed(List.of("a", "b")))
                .isInstanceOf(SearchUnavailableException.class)
                .hasMessageContaining("返回条数与请求不符");
    }

    @Test
    @DisplayName("维度与配置不符：提示换模型要重建整张表")
    void rejectsDimensionMismatch() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"data":[{"index":0,"embedding":[0.1,0.2,0.3]}]}
                """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.embed(List.of("a")))
                .isInstanceOf(SearchUnavailableException.class)
                .hasMessageContaining("维度不符")
                .hasMessageContaining("4");
    }

    @Test
    @DisplayName("上游 5xx：抛不可用，且消息里不出现 api-key")
    void wrapsUpstreamErrorWithoutLeakingKey() {
        server.expect(requestTo(URL)).andRespond(withServerError());

        assertThatThrownBy(() -> client.embed(List.of("a")))
                .isInstanceOf(SearchUnavailableException.class)
                .hasMessageNotContaining("test-key");
    }

    @Test
    @DisplayName("未启用或没配 key：available=false，调用直接抛错")
    void unavailableWhenNotConfigured() {
        props.setEnabled(false);
        assertThat(client.available()).isFalse();
        assertThatThrownBy(() -> client.embed(List.of("a")))
                .isInstanceOf(SearchUnavailableException.class)
                .hasMessageContaining("未启用");

        props.setEnabled(true);
        props.setApiKey("  ");
        assertThat(client.available()).isFalse();
    }

    @Test
    @DisplayName("空输入：不发请求，直接返回空")
    void emptyInputMakesNoCall() {
        assertThat(client.embed(List.of())).isEmpty();
        server.verify(); // 没有期望的请求，任何调用都会让它失败
    }
}

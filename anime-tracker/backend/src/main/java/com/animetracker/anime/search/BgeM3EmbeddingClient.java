package com.animetracker.anime.search;

import com.animetracker.common.config.SemanticSearchProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * BGE-M3 的 embedding 客户端（OpenAI 兼容的 /embeddings 协议）.
 *
 * <p>为什么不用 SDK：这个接口只有一次 POST，用 RestTemplate 反而少一层依赖；
 * 项目里其它三个外部调用（Bangumi、LLM、封面图）也都是这么做的。
 *
 * <p>三处必须校验（失败都抛 {@link SearchUnavailableException}）：
 * <ul>
 *   <li>返回条数与入参条数一致 —— 少了说明上游静默截断，拼回去会错位；</li>
 *   <li>每条维度与配置一致 —— 换模型忘了改配置时的典型症状；</li>
 *   <li>响应体结构可解析 —— 上游 200 但返回错误 JSON 的情况确实存在。</li>
 * </ul>
 */
public class BgeM3EmbeddingClient implements EmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(BgeM3EmbeddingClient.class);

    private final RestTemplate restTemplate;
    private final SemanticSearchProperties props;

    public BgeM3EmbeddingClient(RestTemplate restTemplate, SemanticSearchProperties props) {
        this.restTemplate = restTemplate;
        this.props = props;
    }

    @Override
    public boolean available() {
        return props.isEnabled() && props.getApiKey() != null && !props.getApiKey().isBlank();
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        if (!available()) {
            // 不带出 key 的任何痕迹：这句话会进日志、也可能进工具结果
            throw new SearchUnavailableException("语义检索未启用（enabled=false 或缺少 api-key）");
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", props.getModel());
        body.put("input", texts);
        // 显式要 float：默认编码格式在不同供应商之间不一致
        body.put("encoding_format", "float");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(props.getApiKey());

        EmbeddingResponse resp;
        try {
            resp = restTemplate.postForObject(
                    props.getBaseUrl().replaceAll("/+$", "") + "/embeddings",
                    new HttpEntity<>(body, headers),
                    EmbeddingResponse.class);
        } catch (RestClientException e) {
            log.warn("embedding 调用失败: {}", e.getMessage());
            throw new SearchUnavailableException("embedding 服务调用失败: " + e.getMessage(), e);
        }

        if (resp == null || resp.getData() == null || resp.getData().isEmpty()) {
            throw new SearchUnavailableException("embedding 服务返回空结果");
        }
        if (resp.getData().size() != texts.size()) {
            throw new SearchUnavailableException(
                    "embedding 返回条数与请求不符: 请求 " + texts.size() + " 条, 返回 " + resp.getData().size() + " 条");
        }

        // 按 index 排序：协议里有 index 字段，就不该假设返回顺序与入参一致
        List<Item> items = new ArrayList<>(resp.getData());
        items.sort(Comparator.comparingInt(Item::getIndex));

        List<float[]> out = new ArrayList<>(items.size());
        for (Item item : items) {
            List<Float> vec = item.getEmbedding();
            if (vec == null || vec.size() != props.getDimensions()) {
                int actual = vec == null ? -1 : vec.size();
                throw new SearchUnavailableException(
                        "embedding 维度不符: 配置 " + props.getDimensions() + ", 实际 " + actual
                                + "（换模型后要同时改 dimensions 并重建整个向量表）");
            }
            float[] arr = new float[vec.size()];
            for (int i = 0; i < vec.size(); i++) {
                arr[i] = vec.get(i);
            }
            out.add(arr);
        }
        return out;
    }

    /** OpenAI 兼容的响应体：只取 data[].index / data[].embedding，其余字段忽略 */
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    static class EmbeddingResponse {
        private List<Item> data;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    static class Item {
        private int index;
        private List<Float> embedding;
    }
}

package com.animetracker.common.config;

import com.animetracker.anime.search.BgeM3EmbeddingClient;
import com.animetracker.anime.search.EmbeddingClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;

/**
 * 语义检索相关的 bean.
 *
 * <p>这是第四套 HTTP 客户端（其余三套见 WebConfig 与 LlmConfig）。不复用它们是同一个理由：
 * 超时口径不同，共用一个 bean 之后任何一边调参都要先确认另一边不受影响。
 * 这里的口径是「一次批量编码，正常亚秒级」，20s 是故障判定线。
 */
@Configuration
public class SearchConfig {

    @Bean
    public RestTemplate semanticRestTemplate(SemanticSearchProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.getConnectTimeout());
        factory.setReadTimeout(props.getReadTimeout());
        RestTemplate rt = new RestTemplate(factory);
        // 与项目内其它 HTTP 客户端一致，强制 UTF-8（中文标题进 JSON 时不至于被平台默认编码改写）
        rt.getMessageConverters().add(0,
                new StringHttpMessageConverter(StandardCharsets.UTF_8));
        return rt;
    }

    /**
     * 编码客户端.
     *
     * <p>即使关闭也照常注册：调用方用 {@link EmbeddingClient#available()} 判断，
     * 而不是让 Spring 在注入点缺 bean —— 那样每个调用方都要写 {@code ObjectProvider}，
     * 反倒把「关闭」变成了到处都要处理的分支。
     */
    @Bean
    public EmbeddingClient embeddingClient(SemanticSearchProperties props,
                                           RestTemplate semanticRestTemplate) {
        return new BgeM3EmbeddingClient(semanticRestTemplate, props);
    }
}

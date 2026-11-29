package com.animetracker.anime.search;

import java.util.List;

/**
 * 文本向量化.
 *
 * <p>接口只做一件事：给一批文本，回来一批同维度的向量。上层（编码脚本、
 * 查询路径）不需要知道背后是哪家 API、什么协议 —— 换模型只换实现。
 *
 * <p>为什么是批量而不是单条：一次请求编 16 条，失败就整批失败、整批重试，
 * 比 16 次单条请求少 15 次往返；而且调用方（全量回填）本来就是成批读出来的。
 */
public interface EmbeddingClient {

    /**
     * 当前配置能不能真的调用.
     *
     * <p>false 时调用方应走「语义检索不可用」的分支（工具报错、批跑跳过），
     * 而不是调一次等着它抛异常 —— dev 环境每次启动都试一遍没有意义。
     */
    boolean available();

    /**
     * 批量编码，返回顺序与入参一一对应。
     *
     * @param texts 待编码文本，不能为空列表里的元素留空串（调用方负责过滤）
     * @return 每个元素长度都等于配置的 dimensions
     * @throws SearchUnavailableException 未配置、上游失败、返回条数或维度对不上
     */
    List<float[]> embed(List<String> texts);
}

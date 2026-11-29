package com.animetracker.anime.search;

/**
 * 语义检索当前不可用.
 *
 * <p>「不可用」是一个要传达到调用方的业务状态，不是程序缺陷：没配 key、上游超时、
 * 索引还没建，都属于这一类。刻意用运行时异常而不是返回空列表 ——
 * 空列表会被上层当成「没有找到」，于是用户看到的是「没有这部番」，
 * 而真实原因是系统根本没能检索。两者混在一起，排查时最费时间。
 *
 * <p>异常消息会原样进入工具结果和日志，所以**不能带 api-key**。
 */
public class SearchUnavailableException extends RuntimeException {

    public SearchUnavailableException(String message) {
        super(message);
    }

    public SearchUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}

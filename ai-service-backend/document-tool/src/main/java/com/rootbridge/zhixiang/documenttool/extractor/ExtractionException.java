package com.rootbridge.zhixiang.documenttool.extractor;

/** 文档解析失败（格式损坏、加密、扫描件不可读等） */
public class ExtractionException extends RuntimeException {

    public ExtractionException(String message) {
        super(message);
    }

    public ExtractionException(String message, Throwable cause) {
        super(message, cause);
    }
}

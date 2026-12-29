package com.rootbridge.zhixiang.documenttool.extractor;

import java.util.Set;

/** 可插拔文档提取器契约（子类注册为 Spring Bean 后自动按扩展名路由） */
public interface DocumentExtractor {

    /** 支持的扩展名（不含点，小写），如 pdf / docx / doc / md */
    Set<String> supportedExtensions();

    /** 解析实现名称，便于结果溯源 */
    String backendName();

    /** 从文件字节解析出结构化文本 */
    ExtractResult extract(byte[] content, String fileName);
}

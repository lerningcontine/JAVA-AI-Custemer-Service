package com.rootbridge.zhixiang.aiservioce.vector;

/**
 * RAG 知识类型（知识目录的一级分组）。
 * 可在「RAG 知识管理」中动态创建；类型下挂载文档（archive）与其切块（chunk）。
 *
 * @param id          类型 ID，形如 tp-xxxxxxxx
 * @param name        类型名称（唯一，最长 30 字）
 * @param description 类型描述（可选，最长 200 字）
 * @param builtin     是否初始内置类型（军工 / 个人资料 / 公司资料）
 * @param createdAt   创建时间（毫秒时间戳）
 */
public record KnowledgeType(
        String id,
        String name,
        String description,
        boolean builtin,
        long createdAt
) {
    public static final int MAX_NAME_LENGTH = 30;
    public static final int MAX_DESCRIPTION_LENGTH = 200;
}

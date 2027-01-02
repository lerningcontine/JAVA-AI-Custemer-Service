package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.security.DocAccessScope;

/**
 * 一次问答的检索参数（替代原先 7~8 个散落参数的方法签名）。
 *
 * @param question    用户问题
 * @param typeId      限定知识类型 ID（可空）
 * @param category    限定知识类型名称（可空；typeId 指定时忽略）
 * @param accessScope 本次生效的文档访问范围（已由 ChatAccessContextResolver 完成角色集合 ∩ 请求上限）
 * @param topK        引用条数（可空，默认 rag.top-k）
 * @param useRag      是否启用知识库增强（可空，默认 true）
 */
public record ChatQuery(String question, String typeId, String category, DocAccessScope accessScope,
                        Integer topK, Boolean useRag) {
}

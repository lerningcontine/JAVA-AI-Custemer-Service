package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.security.DocAccessScope;

import java.util.List;
import java.util.Map;

/** 规范化后的对话指令：由 {@link ChatCommandFactory} 从请求体 DTO 与访问范围构建 */
public record ChatCommand(String question,
                          List<Map<String, Object>> history,
                          String typeId,
                          String category,
                          DocAccessScope accessScope,
                          Integer topK,
                          Boolean useRag,
                          Double temperature,
                          Integer maxTokens,
                          String conversationId) {
}

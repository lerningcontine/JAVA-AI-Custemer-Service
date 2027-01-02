package com.rootbridge.zhixiang.aiservioce.controller;

import com.rootbridge.zhixiang.aiservioce.common.ApiResponse;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.model.dto.ChatRequest;
import com.rootbridge.zhixiang.aiservioce.model.dto.SessionTitleRequest;
import com.rootbridge.zhixiang.aiservioce.security.ChatAccessContextResolver;
import com.rootbridge.zhixiang.aiservioce.service.ChatCommand;
import com.rootbridge.zhixiang.aiservioce.service.ChatCommandFactory;
import com.rootbridge.zhixiang.aiservioce.service.ChatConversationService;
import com.rootbridge.zhixiang.aiservioce.service.ChatInfoService;
import com.rootbridge.zhixiang.aiservioce.service.ChatSessionService;
import com.rootbridge.zhixiang.aiservioce.service.KnowledgeReferenceService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/**
 * AI 智能客服接口控制器（经网关 /user-serv/ai-serv/api/chat/**）。
 * 仅负责 HTTP 参数绑定与响应封装，业务逻辑在 service 层：
 * <ul>
 *   <li>{@code GET    /api/chat/info}                       对话模型与知识库状态 → ChatInfoService</li>
 *   <li>{@code POST   /api/chat}                            非流式问答 → ChatConversationService</li>
 *   <li>{@code POST   /api/chat/stream}                     流式问答（SSE）→ ChatStreamEmitter + ChatConversationService</li>
 *   <li>{@code GET    /api/chat/reference}                  参考知识详情 → KnowledgeReferenceService</li>
 *   <li>{@code GET/POST/PUT/DELETE /api/chat/sessions/**}   会话管理 → ChatSessionService</li>
 * </ul>
 * 权限：AdminRoleFilter 按当前所选角色校验 ai-chat:view 并写入可访问等级集合，
 * {@link ChatAccessContextResolver} 解析为 {@code DocAccessScope}，请求体 clearance 只能在其基础上收窄。
 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final ChatConversationService conversationService;
    private final ChatSessionService sessionService;
    private final ChatInfoService infoService;
    private final ChatCommandFactory commandFactory;
    private final ChatStreamEmitter streamEmitter;
    private final KnowledgeReferenceService referenceService;
    private final ChatAccessContextResolver accessResolver;

    public ChatController(ChatConversationService conversationService, ChatSessionService sessionService,
                          ChatInfoService infoService, ChatCommandFactory commandFactory,
                          ChatStreamEmitter streamEmitter, KnowledgeReferenceService referenceService,
                          ChatAccessContextResolver accessResolver) {
        this.conversationService = conversationService;
        this.sessionService = sessionService;
        this.infoService = infoService;
        this.commandFactory = commandFactory;
        this.streamEmitter = streamEmitter;
        this.referenceService = referenceService;
        this.accessResolver = accessResolver;
    }

    /** 对话模型与会话存储状态：前端进入页面时展示模型名、是否就绪、记忆是否可用 */
    @GetMapping("/info")
    public ApiResponse<Map<String, Object>> info(HttpServletRequest request) {
        return ApiResponse.ok(infoService.info(accessResolver.roleScope(request)));
    }

    /** 单条参考知识详情：按 chunkId 返回完整内容与全部元信息（按等级集合精确校验） */
    @GetMapping("/reference")
    public ApiResponse<Map<String, Object>> reference(@RequestParam String chunkId, HttpServletRequest request) {
        return ApiResponse.ok(referenceService.detail(chunkId, accessResolver.roleScope(request)));
    }

    // ==================== 会话管理（服务端持久化：MySQL + Redis 缓存） ====================

    /** 当前用户的会话列表（有消息的会话，按最近更新倒序） */
    @GetMapping("/sessions")
    public ApiResponse<Map<String, Object>> listSessions(HttpServletRequest request) {
        return ApiResponse.ok(sessionService.listSessions(accessResolver.requireUserId(request)));
    }

    /** 新建空会话（服务端生成 conversationId） */
    @PostMapping("/sessions")
    public ApiResponse<Map<String, Object>> createSession(@RequestBody(required = false) SessionTitleRequest body,
                                                          HttpServletRequest request) {
        String userId = accessResolver.requireUserId(request);
        return ApiResponse.ok(sessionService.createSession(userId, body == null ? null : body.title));
    }

    /** 会话详情：会话元信息 + 最近消息（含参考知识元信息） */
    @GetMapping("/sessions/{conversationId}")
    public ApiResponse<Map<String, Object>> getSession(@PathVariable String conversationId,
                                                       HttpServletRequest request) {
        return ApiResponse.ok(sessionService.getSession(conversationId, accessResolver.requireUserId(request)));
    }

    /** 重命名会话 */
    @PutMapping("/sessions/{conversationId}")
    public ApiResponse<Map<String, Object>> renameSession(@PathVariable String conversationId,
                                                          @RequestBody(required = false) SessionTitleRequest body,
                                                          HttpServletRequest request) {
        String userId = accessResolver.requireUserId(request);
        return ApiResponse.ok(sessionService.renameSession(conversationId, userId,
                body == null ? null : body.title));
    }

    /** 删除会话及其消息 */
    @DeleteMapping("/sessions/{conversationId}")
    public ApiResponse<Map<String, Object>> deleteSession(@PathVariable String conversationId,
                                                          HttpServletRequest request) {
        return ApiResponse.ok(sessionService.deleteSession(conversationId,
                accessResolver.requireUserId(request)));
    }

    /** 清空会话消息（保留会话与标题） */
    @DeleteMapping("/sessions/{conversationId}/messages")
    public ApiResponse<Map<String, Object>> clearSession(@PathVariable String conversationId,
                                                         HttpServletRequest request) {
        return ApiResponse.ok(sessionService.clearSession(conversationId,
                accessResolver.requireUserId(request)));
    }

    // ==================== 对话 ====================

    /** 非流式问答：直接返回完整回答（带 conversationId，本轮问答落库） */
    @PostMapping
    public ApiResponse<Map<String, Object>> chat(@RequestBody(required = false) ChatRequest body,
                                                 HttpServletRequest request) {
        String userId = accessResolver.requireUserId(request);
        return ApiResponse.ok(conversationService.complete(commandOf(body, request), userId));
    }

    /** 流式问答（SSE）：status → meta → delta* → done，异常时 error；done 携带最终 conversationId */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody(required = false) ChatRequest body, HttpServletRequest request) {
        String userId = accessResolver.requireUserId(request);
        return streamEmitter.open(userId, () -> commandOf(body, request));
    }

    /** 请求体 DTO + 本次生效访问范围（角色等级集合 ∩ 请求 clearance 上限）→ 规范化对话指令 */
    private ChatCommand commandOf(ChatRequest body, HttpServletRequest request) {
        DataLevel cap = DataLevel.parseNullable(body == null ? null : body.clearance);
        return commandFactory.from(body, accessResolver.resolveScope(request, cap));
    }
}

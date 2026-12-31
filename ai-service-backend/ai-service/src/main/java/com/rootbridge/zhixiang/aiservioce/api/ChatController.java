package com.rootbridge.zhixiang.aiservioce.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.config.VllmProperties;
import com.rootbridge.zhixiang.aiservioce.service.ChatMemoryStore;
import com.rootbridge.zhixiang.aiservioce.service.ChatService;
import com.rootbridge.zhixiang.aiservioce.service.HumanTransferDetector;
import com.rootbridge.zhixiang.aiservioce.service.KnowledgeCatalogService;
import com.rootbridge.zhixiang.aiservioce.vector.DataLevel;
import jakarta.annotation.PreDestroy;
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

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AI 智能客服接口（经网关 /user-serv/ai-serv/api/chat/**）。
 * <ul>
 *   <li>{@code GET    /api/chat/info}                       对话模型、知识库增强与会话存储状态</li>
 *   <li>{@code POST   /api/chat}                            非流式问答（返回回答 + 知识库引用 + conversationId）</li>
 *   <li>{@code POST   /api/chat/stream}                     流式问答（SSE：status → meta → delta… → done / error）</li>
 *   <li>{@code GET    /api/chat/reference}                  参考知识详情（按 chunkId 返回完整内容与元信息，带密级校验）</li>
 *   <li>{@code GET    /api/chat/sessions}                   当前用户会话列表</li>
 *   <li>{@code POST   /api/chat/sessions}                   新建空会话（返回 conversationId）</li>
 *   <li>{@code GET    /api/chat/sessions/{id}}              会话详情（含最近消息与引用元信息）</li>
 *   <li>{@code PUT    /api/chat/sessions/{id}}              重命名会话</li>
 *   <li>{@code DELETE /api/chat/sessions/{id}}              删除会话及其消息</li>
 *   <li>{@code DELETE /api/chat/sessions/{id}/messages}     清空会话消息（保留会话）</li>
 * </ul>
 * 所有已登录用户均可调用；会话按 X-User-Id 归属隔离，密级策略：按当前所选角色在「角色管理」中配置的文档访问密级收敛检索范围（超级管理员固定 L1，缺省 L4）。
 * 请求体：{ message | question, conversationId?, history?: [{role, content}], typeId? | category?, clearance?, topK?, useRag?, temperature?, maxTokens? }
 * 带 conversationId 时服务端会话记忆优先（最近 history-max-messages 条），否则退回请求体 history。
 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final long STREAM_TIMEOUT_MS = 240_000L;
    private static final int MAX_STREAM_THREADS = 4;
    private static final String TRANSFER_REPLY = "好的，正在为您转接人工客服，请稍候～";

    private final ChatService chatService;
    private final ChatMemoryStore memoryStore;
    private final VllmClient vllm;
    private final RagProperties rag;
    private final VllmProperties vllmProperties;
    private final KnowledgeCatalogService catalog;
    private final ObjectMapper objectMapper;
    private final ExecutorService streamExecutor;

    public ChatController(ChatService chatService, ChatMemoryStore memoryStore, VllmClient vllm,
                          RagProperties rag, VllmProperties vllmProperties, KnowledgeCatalogService catalog,
                          ObjectMapper objectMapper) {
        this.chatService = chatService;
        this.memoryStore = memoryStore;
        this.vllm = vllm;
        this.rag = rag;
        this.vllmProperties = vllmProperties;
        this.catalog = catalog;
        this.objectMapper = objectMapper;
        AtomicInteger seq = new AtomicInteger();
        this.streamExecutor = Executors.newFixedThreadPool(MAX_STREAM_THREADS, r -> {
            Thread t = new Thread(r, "chat-stream-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    public void shutdown() {
        streamExecutor.shutdownNow();
    }

    /** 对话模型与会话存储状态：前端进入页面时展示模型名、是否就绪、记忆是否可用 */
    @GetMapping("/info")
    public ApiResponse<Map<String, Object>> info(HttpServletRequest request) {
        VllmProperties.Chat cfg = vllmProperties.getChat();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("model", cfg.getModel());
        data.put("temperature", cfg.getTemperature());
        data.put("maxTokens", cfg.getMaxTokens());
        data.put("historyMaxMessages", cfg.getHistoryMaxMessages());
        data.put("ragTopK", rag.getTopK());
        // 当前所选角色的文档访问密级（角色管理配置）：L1 最高可访问 L1~L4，L4 仅可访问公开资料
        data.put("docClearance", maxAccess(request).name());
        try {
            List<String> models = vllm.listChatModels();
            data.put("ready", models.contains(vllm.chatModel()));
            data.put("availableModels", models);
            data.put("error", models.contains(vllm.chatModel()) ? null : "对话模型 " + cfg.getModel() + " 未在 vLLM 服务中加载");
        } catch (VllmClient.VllmException e) {
            data.put("ready", false);
            data.put("availableModels", List.of());
            data.put("error", e.getMessage());
        }
        data.put("memory", memoryStore.status());
        return ApiResponse.ok(data);
    }

    /** 单条参考知识详情：按 chunkId 返回完整内容与全部元信息（带密级校验） */
    @GetMapping("/reference")
    public ApiResponse<Map<String, Object>> reference(@RequestParam String chunkId, HttpServletRequest request) {
        DataLevel maxAccess = maxAccess(request);
        return ApiResponse.ok(chatService.referenceDetail(chunkId, maxAccess));
    }

    // ==================== 会话管理（服务端持久化：MySQL + Redis 缓存） ====================

    /** 当前用户的会话列表（有消息的会话，按最近更新倒序） */
    @GetMapping("/sessions")
    public ApiResponse<Map<String, Object>> listSessions(HttpServletRequest request) {
        String userId = requireUserId(request);
        List<Map<String, Object>> list = memoryStore.listSessions(userId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessions", list);
        data.put("total", list.size());
        return ApiResponse.ok(data);
    }

    /** 新建空会话（服务端生成 conversationId） */
    @PostMapping("/sessions")
    public ApiResponse<Map<String, Object>> createSession(@RequestBody(required = false) Map<String, Object> body,
                                                          HttpServletRequest request) {
        String userId = requireUserId(request);
        String title = body == null ? null : str(body.get("title"));
        return ApiResponse.ok(memoryStore.createSession(userId, title));
    }

    /** 会话详情：会话元信息 + 最近消息（含参考知识元信息） */
    @GetMapping("/sessions/{conversationId}")
    public ApiResponse<Map<String, Object>> getSession(@PathVariable String conversationId,
                                                       HttpServletRequest request) {
        String userId = requireUserId(request);
        Map<String, Object> session = memoryStore.getSession(conversationId, userId);
        if (session == null) {
            throw new IllegalArgumentException("会话不存在或已删除");
        }
        return ApiResponse.ok(session);
    }

    /** 重命名会话 */
    @PutMapping("/sessions/{conversationId}")
    public ApiResponse<Map<String, Object>> renameSession(@PathVariable String conversationId,
                                                          @RequestBody(required = false) Map<String, Object> body,
                                                          HttpServletRequest request) {
        String userId = requireUserId(request);
        String title = body == null ? null : str(body.get("title"));
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("会话标题不能为空");
        }
        String t = title.trim();
        if (t.length() > 100) {
            throw new IllegalArgumentException("会话标题过长，请控制在 100 字以内");
        }
        boolean ok = memoryStore.renameSession(conversationId, userId, t);
        if (!ok) {
            throw new IllegalArgumentException("会话不存在或已删除");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", conversationId);
        data.put("title", t);
        return ApiResponse.ok(data);
    }

    /** 删除会话及其消息 */
    @DeleteMapping("/sessions/{conversationId}")
    public ApiResponse<Map<String, Object>> deleteSession(@PathVariable String conversationId,
                                                          HttpServletRequest request) {
        String userId = requireUserId(request);
        boolean ok = memoryStore.deleteSession(conversationId, userId);
        if (!ok) {
            throw new IllegalArgumentException("会话不存在或已删除");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", conversationId);
        data.put("deleted", true);
        return ApiResponse.ok(data);
    }

    /** 清空会话消息（保留会话与标题） */
    @DeleteMapping("/sessions/{conversationId}/messages")
    public ApiResponse<Map<String, Object>> clearSession(@PathVariable String conversationId,
                                                         HttpServletRequest request) {
        String userId = requireUserId(request);
        boolean ok = memoryStore.clearSession(conversationId, userId);
        if (!ok) {
            throw new IllegalArgumentException("会话不存在或已删除");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", conversationId);
        data.put("cleared", true);
        return ApiResponse.ok(data);
    }

    // ==================== 对话 ====================

    /** 非流式问答：直接返回完整回答（带 conversationId，本轮问答落库） */
    @PostMapping
    public ApiResponse<Map<String, Object>> chat(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String userId = requireUserId(request);
        ChatRequest req = parse(body, request);
        if (HumanTransferDetector.isTransferIntent(req.question())) {
            return ApiResponse.ok(transferResult(req, userId));
        }
        List<Map<String, Object>> history = effectiveHistory(req, userId);
        ChatService.Prepared prepared = chatService.prepare(req.question(), history, req.typeId(), req.category(),
                req.clearance(), req.allowedLevels(), req.topK(), req.useRag());
        Map<String, Object> data = chatService.complete(prepared, req.temperature(), req.maxTokens());
        String model = vllm.chatModel();
        data.put("model", model);
        ChatMemoryStore.SavedTurn saved = memoryStore.saveTurn(req.conversationId(), userId, prepared.question(),
                str(data.get("reply")), model, clearanceName(prepared), intVal(data.get("latencyMs")),
                prepared.references());
        data.put("conversationId", saved.conversationId());
        data.put("conversationTitle", saved.title());
        data.put("memoryPersisted", saved.persisted());
        Map<String, Object> conversation = new LinkedHashMap<>();
        conversation.put("conversationId", saved.conversationId());
        conversation.put("messages", prepared.messages().size());
        data.put("conversation", conversation);
        return ApiResponse.ok(data);
    }

    /** 流式问答（SSE）：status → meta → delta* → done，异常时 error；done 携带最终 conversationId */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String userId = requireUserId(request);
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        AtomicBoolean closed = new AtomicBoolean(false);
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> {
            closed.set(true);
            emitter.complete();
        });
        emitter.onError(e -> closed.set(true));

        streamExecutor.submit(() -> {
            try {
                ChatRequest req = parse(body, request);
                if (HumanTransferDetector.isTransferIntent(req.question())) {
                    sendTransferStream(emitter, req, userId);
                    return;
                }
                send(emitter, "status", Map.of("stage", "retrieving", "text", "正在检索知识库…"));
                if (closed.get()) {
                    return;
                }
                List<Map<String, Object>> history = effectiveHistory(req, userId);
                ChatService.Prepared prepared = chatService.prepare(req.question(), history, req.typeId(),
                        req.category(), req.clearance(), req.allowedLevels(), req.topK(), req.useRag());

                String model = vllm.chatModel();
                Map<String, Object> meta = chatService.meta(prepared);
                meta.put("model", model);
                if (req.conversationId() != null) {
                    meta.put("conversationId", req.conversationId());
                }
                send(emitter, "meta", meta);
                send(emitter, "status", Map.of("stage", "generating",
                        "text", prepared.ragDegraded()
                                ? "知识库检索暂不可用，正在基于通用知识回答…"
                                : (prepared.ragEnabled()
                                ? (prepared.references().isEmpty()
                                ? "知识库未命中相关资料，正在基于通用知识回答…"
                                : "已命中 " + prepared.references().size() + " 条知识，正在生成回答…")
                                : "正在生成回答…")));

                VllmClient.ChatResult result = chatService.stream(prepared, req.temperature(), req.maxTokens(), delta -> {
                    if (closed.get()) {
                        throw new ClientClosedException();
                    }
                    send(emitter, "delta", Map.of("content", delta));
                });

                // 完整回答生成后落库（MySQL），再把带 conversationId 的 done 推给前端
                ChatMemoryStore.SavedTurn saved = memoryStore.saveTurn(req.conversationId(), userId,
                        prepared.question(), result.content(), model, clearanceName(prepared),
                        (int) Math.min(Integer.MAX_VALUE, result.elapsedMs()), prepared.references());
                Map<String, Object> done = chatService.payload(prepared, result);
                done.put("conversationId", saved.conversationId());
                done.put("conversationTitle", saved.title());
                done.put("memoryPersisted", saved.persisted());
                send(emitter, "done", done);
                emitter.complete();
            } catch (ClientClosedException e) {
                closed.set(true);
                try {
                    emitter.complete();
                } catch (Exception ignore) {
                    // 已断开
                }
            } catch (Exception e) {
                if (!closed.compareAndSet(false, true)) {
                    return;
                }
                try {
                    send(emitter, "error", Map.of("msg", friendlyError(e), "stage", "chat"));
                    emitter.complete();
                } catch (Exception ignore) {
                    // 客户端已断开
                }
            }
        });
        return emitter;
    }

    // ==================== 转人工意图 ====================

    /** 转人工意图：非流式响应（与普通回答同结构 + transfer=true）并落库 */
    private Map<String, Object> transferResult(ChatRequest req, String userId) {
        String model = "transfer-router";
        Map<String, Object> data = transferPayload(req, model);
        ChatMemoryStore.SavedTurn saved = memoryStore.saveTurn(req.conversationId(), userId, req.question(),
                TRANSFER_REPLY, model, req.clearance() == null ? null : req.clearance().name(), 0, List.of());
        data.put("conversationId", saved.conversationId());
        data.put("conversationTitle", saved.title());
        data.put("memoryPersisted", saved.persisted());
        Map<String, Object> conversation = new LinkedHashMap<>();
        conversation.put("conversationId", saved.conversationId());
        conversation.put("messages", 2);
        data.put("conversation", conversation);
        return data;
    }

    private Map<String, Object> transferPayload(ChatRequest req, String model) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reply", TRANSFER_REPLY);
        data.put("model", model);
        data.put("finishReason", "transfer");
        data.put("latencyMs", 0L);
        data.put("ragEnabled", false);
        data.put("retrieved", 0);
        data.put("contextChars", 0);
        data.put("clearance", req.clearance() == null ? null : req.clearance().name());
        data.put("topK", req.topK());
        data.put("references", List.of());
        data.put("transfer", true);
        data.put("transferTip", "识别到转人工意图，正在为您接入人工客服");
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("promptTokens", 0);
        usage.put("completionTokens", 0);
        usage.put("totalTokens", 0);
        data.put("usage", usage);
        return data;
    }

    /** 转人工意图的流式响应：status → meta(transfer) → delta → done（带 conversationId + transfer） */
    private void sendTransferStream(SseEmitter emitter, ChatRequest req, String userId) {
        String model = "transfer-router";
        send(emitter, "status", Map.of("stage", "transfer", "text", "识别到转人工需求，正在为您转接人工客服…"));
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("ragEnabled", false);
        meta.put("retrieved", 0);
        meta.put("contextChars", 0);
        meta.put("clearance", req.clearance() == null ? null : req.clearance().name());
        meta.put("topK", req.topK());
        meta.put("references", List.of());
        meta.put("model", model);
        meta.put("transfer", true);
        meta.put("transferTip", "识别到转人工意图，正在为您接入人工客服");
        send(emitter, "meta", meta);
        send(emitter, "delta", Map.of("content", TRANSFER_REPLY));
        ChatMemoryStore.SavedTurn saved = memoryStore.saveTurn(req.conversationId(), userId, req.question(),
                TRANSFER_REPLY, model, req.clearance() == null ? null : req.clearance().name(), 0, List.of());
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("reply", TRANSFER_REPLY);
        done.put("model", model);
        done.put("finishReason", "transfer");
        done.put("latencyMs", 0L);
        done.put("ragEnabled", false);
        done.put("retrieved", 0);
        done.put("contextChars", 0);
        done.put("clearance", req.clearance() == null ? null : req.clearance().name());
        done.put("topK", req.topK());
        done.put("references", List.of());
        done.put("transfer", true);
        done.put("transferTip", "识别到转人工意图，正在为您接入人工客服");
        done.put("conversationId", saved.conversationId());
        done.put("conversationTitle", saved.title());
        done.put("memoryPersisted", saved.persisted());
        send(emitter, "done", done);
        emitter.complete();
    }

    /**
     * 服务端会话记忆优先：带 conversationId 且属于当前用户时取服务端最近历史；
     * 否则（新会话 / 会话不存在 / 属于他人 / 存储不可用）退回请求体 history，保证降级时仍有记忆。
     */
    private List<Map<String, Object>> effectiveHistory(ChatRequest req, String userId) {
        int max = Math.max(0, vllmProperties.getChat().getHistoryMaxMessages());
        if (max > 0 && req.conversationId() != null) {
            List<Map<String, Object>> server = memoryStore.loadHistory(req.conversationId(), userId, max);
            if (!server.isEmpty()) {
                return server;
            }
        }
        return req.history();
    }

    /** 解析请求体 + 身份密级收敛 */
    private ChatRequest parse(Map<String, Object> body, HttpServletRequest request) {
        if (body == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String question = str(body.get("message"));
        if (question == null || question.isBlank()) {
            question = str(body.get("question"));
        }
        String typeId = str(body.get("typeId"));
        String category = str(body.get("category"));
        if (typeId != null && !typeId.isBlank()) {
            typeId = catalog.requireType(typeId.trim()).id();
            category = null;
        } else if (category != null && !category.isBlank()) {
            category = category.trim();
        } else {
            category = null;
        }

        DataLevel maxAccess = maxAccess(request);
        DataLevel requested = DataLevel.parseNullable(str(body.get("clearance")));
        DataLevel clearance = DataLevel.clamp(requested, maxAccess);
        // 当前所选角色的可访问文档等级集合（角色管理勾选），请求体 clearance 仅作为本次检索的上限再收窄
        List<DataLevel> allowedLevels = allowedLevels(request, requested, maxAccess);

        Boolean useRag = boolVal(body.get("useRag"));
        Integer topK = intVal(body.get("topK"));
        Double temperature = dblVal(body.get("temperature"));
        Integer maxTokens = intVal(body.get("maxTokens"));

        String conversationId = str(body.get("conversationId"));
        if (conversationId == null || conversationId.isBlank()) {
            conversationId = str(body.get("conversation_id"));
        }
        conversationId = conversationId == null ? null : conversationId.trim();
        if (conversationId != null && (conversationId.isEmpty() || conversationId.length() > 40)) {
            conversationId = null;
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> history = body.get("history") instanceof List<?> list
                ? (List<Map<String, Object>>) list : List.of();
        return new ChatRequest(question, history, typeId, category, clearance, allowedLevels, topK, useRag,
                temperature, maxTokens, conversationId);
    }

    /**
     * 当前所选角色的可访问文档等级集合：AdminRoleFilter 按角色管理勾选的等级集合写入 X-Doc-Levels（如 "L3,L4"）。
     * 请求体中的 clearance 若指定，则按「密级不高于 clearance」再收窄（如角色可访问 L3/L4，本次传 L4 则只看公开资料）。
     * 未写入 X-Doc-Levels（旧链路 / 直接调用）时按 X-Doc-Clearance 的层级语义展开兜底。
     */
    private List<DataLevel> allowedLevels(HttpServletRequest request, DataLevel requested, DataLevel maxAccess) {
        Object attr = request.getAttribute("X-Doc-Levels");
        List<DataLevel> roleLevels;
        if (attr == null || String.valueOf(attr).isBlank()) {
            roleLevels = DataLevel.accessibleLevels(maxAccess == null ? DataLevel.L4 : maxAccess);
        } else {
            roleLevels = DataLevel.parseLevels(List.of(String.valueOf(attr)));
            if (roleLevels == null) {
                roleLevels = List.of();
            }
        }
        if (requested == null) {
            return roleLevels;
        }
        List<DataLevel> cap = DataLevel.accessibleLevels(requested);
        List<DataLevel> result = new ArrayList<>();
        for (DataLevel level : roleLevels) {
            if (cap != null && cap.contains(level)) {
                result.add(level);
            }
        }
        return result;
    }

    /**
     * 当前所选角色的文档访问密级上限：由 user-permissions /system_front/menus 的 docLevel 计算
     * （角色管理 → 文档访问密级；超级管理员固定 L1），AdminRoleFilter 写入 X-Doc-Clearance；
     * 缺失时按 L4（仅公开资料）保守兜底。请求体中的 clearance 会被收敛到该上限以内。
     */
    private DataLevel maxAccess(HttpServletRequest request) {
        Object attr = request.getAttribute("X-Doc-Clearance");
        if (attr == null) {
            return DataLevel.L4;
        }
        DataLevel level = DataLevel.parseNullable(String.valueOf(attr));
        return level == null ? DataLevel.L4 : level;
    }

    private static String requireUserId(HttpServletRequest request) {
        String id = request.getHeader("X-User-Id");
        if (id == null || id.isBlank()) {
            throw new SecurityException("未登录或缺少用户身份");
        }
        return id.trim();
    }

    private static String clearanceName(ChatService.Prepared prepared) {
        return prepared.clearance() == null ? null : prepared.clearance().name();
    }

    private void send(SseEmitter emitter, String event, Object data) {
        try {
            String json = objectMapper.writeValueAsString(data);
            emitter.send(SseEmitter.event().name(event).data(json));
        } catch (IOException | IllegalStateException e) {
            throw new ClientClosedException();
        }
    }

    private static String friendlyError(Throwable e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (e instanceof VllmClient.VllmException) {
            if (msg.startsWith("向量服务")) {
                return "知识库向量服务暂时不可用（向量检索/向量化服务未就绪），请稍后重试";
            }
            if (msg.contains("连接失败") || msg.contains("不可达") || msg.contains("Connection refused")) {
                return "AI 问答模型暂时不可用（对话服务未启动或正在加载），请稍后重试";
            }
            return "AI 问答生成失败：" + msg;
        }
        return msg;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Integer intVal(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double dblVal(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Boolean boolVal(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(String.valueOf(o).trim());
    }

    private record ChatRequest(String question, List<Map<String, Object>> history, String typeId, String category,
                               DataLevel clearance, List<DataLevel> allowedLevels, Integer topK, Boolean useRag,
                               Double temperature, Integer maxTokens, String conversationId) {}

    /** 客户端断开或 emitter 不可写时中止生成 */
    private static class ClientClosedException extends RuntimeException {
        ClientClosedException() {
            super(null, null, false, false);
        }
    }
}

package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import com.rootbridge.zhixiang.aiservioce.repository.ChatMemoryRepository;
import com.rootbridge.zhixiang.aiservioce.security.DocAccessScope;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 对话轮次编排服务：非流式回答与流式回答共用同一套业务链路。
 * <ol>
 *   <li>转人工意图识别（命中则直接返回转接文案并落库）；</li>
 *   <li>取服务端会话历史 → {@link ChatService#prepare} 检索与拼装提示词；</li>
 *   <li>调用模型（流式时通过 {@link StreamSink} 输出事件）并落库；</li>
 *   <li>组装响应体（含 conversationId / 引用 / 用量）。</li>
 * </ol>
 * 传输层（SSE 事件序列化）由 controller 层的 {@code ChatStreamEmitter} 负责。
 */
@Service
public class ChatConversationService {

    private static final String TRANSFER_REPLY = "好的，正在为您转接人工客服，请稍候～";
    private static final String TRANSFER_MODEL = "transfer-router";

    private final ChatService chatService;
    private final ChatSessionService sessionService;
    private final VllmClient vllm;

    public ChatConversationService(ChatService chatService, ChatSessionService sessionService, VllmClient vllm) {
        this.chatService = chatService;
        this.sessionService = sessionService;
        this.vllm = vllm;
    }

    /** 流式回答的事件输出口（由 web 层实现为 SSE 事件） */
    public interface StreamSink {
        void status(String stage, String text);

        void meta(Map<String, Object> meta);

        void delta(String content);

        void done(Map<String, Object> data);
    }

    /** 客户端断开或 emitter 不可写时中止生成 */
    public static class ClientClosedException extends RuntimeException {
        public ClientClosedException() {
            super(null, null, false, false);
        }
    }

    /** 非流式问答：返回完整回答（带 conversationId，本轮问答落库） */
    public Map<String, Object> complete(ChatCommand cmd, String userId) {
        if (HumanTransferDetector.isTransferIntent(cmd.question())) {
            return transferResult(cmd, userId);
        }
        List<Map<String, Object>> history = sessionService.effectiveHistory(
                cmd.conversationId(), cmd.history(), userId);
        ChatService.Prepared prepared = chatService.prepare(queryOf(cmd), history);
        Map<String, Object> data = chatService.complete(prepared, cmd.temperature(), cmd.maxTokens());
        String model = vllm.chatModel();
        data.put("model", model);
        ChatMemoryRepository.SavedTurn saved = sessionService.saveTurn(cmd.conversationId(), userId,
                prepared.question(), str(data.get("reply")), model, clearanceName(prepared.accessScope()),
                intVal(data.get("latencyMs")), prepared.references());
        data.put("conversationId", saved.conversationId());
        data.put("conversationTitle", saved.title());
        data.put("memoryPersisted", saved.persisted());
        Map<String, Object> conversation = new LinkedHashMap<>();
        conversation.put("conversationId", saved.conversationId());
        conversation.put("messages", prepared.messages().size());
        data.put("conversation", conversation);
        return data;
    }

    /** 流式问答：status → meta → delta* → done（通过 StreamSink 输出，异常由调用方转换为 error 事件） */
    public void stream(ChatCommand cmd, String userId, StreamSink sink) {
        if (HumanTransferDetector.isTransferIntent(cmd.question())) {
            sendTransferStream(sink, cmd, userId);
            return;
        }
        sink.status("retrieving", "正在检索知识库…");
        List<Map<String, Object>> history = sessionService.effectiveHistory(
                cmd.conversationId(), cmd.history(), userId);
        ChatService.Prepared prepared = chatService.prepare(queryOf(cmd), history);

        String model = vllm.chatModel();
        Map<String, Object> meta = chatService.meta(prepared);
        meta.put("model", model);
        if (cmd.conversationId() != null) {
            meta.put("conversationId", cmd.conversationId());
        }
        sink.meta(meta);
        sink.status("generating", generatingText(prepared));

        VllmClient.ChatResult result = chatService.stream(prepared, cmd.temperature(), cmd.maxTokens(),
                sink::delta);

        // 完整回答生成后落库（MySQL），再把带 conversationId 的 done 推给前端
        ChatMemoryRepository.SavedTurn saved = sessionService.saveTurn(cmd.conversationId(), userId,
                prepared.question(), result.content(), model, clearanceName(prepared.accessScope()),
                (int) Math.min(Integer.MAX_VALUE, result.elapsedMs()), prepared.references());
        Map<String, Object> done = chatService.payload(prepared, result);
        done.put("conversationId", saved.conversationId());
        done.put("conversationTitle", saved.title());
        done.put("memoryPersisted", saved.persisted());
        sink.done(done);
    }

    /** 生成阶段状态文案 */
    public static String generatingText(ChatService.Prepared prepared) {
        if (prepared.ragDegraded()) {
            return "知识库检索暂不可用，正在基于通用知识回答…";
        }
        if (!prepared.ragEnabled()) {
            return "正在生成回答…";
        }
        if (prepared.references().isEmpty()) {
            return "知识库未命中相关资料，正在基于通用知识回答…";
        }
        return "已命中 " + prepared.references().size() + " 条知识，正在生成回答…";
    }

    /** 对外错误文案（区分向量服务与对话模型不可用） */
    public static String friendlyError(Throwable e) {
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

    // ==================== 转人工意图 ====================

    /** 转人工意图：非流式响应（与普通回答同结构 + transfer=true）并落库 */
    private Map<String, Object> transferResult(ChatCommand cmd, String userId) {
        Map<String, Object> data = transferFields(cmd, TRANSFER_MODEL);
        data.put("usage", zeroUsage());
        ChatMemoryRepository.SavedTurn saved = sessionService.saveTurn(cmd.conversationId(), userId, cmd.question(),
                TRANSFER_REPLY, TRANSFER_MODEL, clearanceName(cmd.accessScope()), 0, List.of());
        data.put("conversationId", saved.conversationId());
        data.put("conversationTitle", saved.title());
        data.put("memoryPersisted", saved.persisted());
        Map<String, Object> conversation = new LinkedHashMap<>();
        conversation.put("conversationId", saved.conversationId());
        conversation.put("messages", 2);
        data.put("conversation", conversation);
        return data;
    }

    /** 转人工意图的流式响应：status → meta(transfer) → delta → done（带 conversationId + transfer） */
    private void sendTransferStream(StreamSink sink, ChatCommand cmd, String userId) {
        sink.status("transfer", "识别到转人工需求，正在为您转接人工客服…");
        Map<String, Object> meta = transferFields(cmd, TRANSFER_MODEL);
        meta.remove("reply");
        meta.remove("finishReason");
        meta.remove("latencyMs");
        sink.meta(meta);
        sink.delta(TRANSFER_REPLY);
        ChatMemoryRepository.SavedTurn saved = sessionService.saveTurn(cmd.conversationId(), userId, cmd.question(),
                TRANSFER_REPLY, TRANSFER_MODEL, clearanceName(cmd.accessScope()), 0, List.of());
        Map<String, Object> done = transferFields(cmd, TRANSFER_MODEL);
        done.put("conversationId", saved.conversationId());
        done.put("conversationTitle", saved.title());
        done.put("memoryPersisted", saved.persisted());
        sink.done(done);
    }

    /** 转人工回答的公共字段（非流式 payload、流式 meta 与 done 共用） */
    private static Map<String, Object> transferFields(ChatCommand cmd, String model) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("reply", TRANSFER_REPLY);
        m.put("model", model);
        m.put("finishReason", "transfer");
        m.put("latencyMs", 0L);
        m.put("ragEnabled", false);
        m.put("ragDegraded", false);
        m.put("retrieved", 0);
        m.put("contextChars", 0);
        m.put("clearance", clearanceName(cmd.accessScope()));
        m.put("topK", cmd.topK());
        m.put("references", List.of());
        m.put("transfer", true);
        m.put("transferTip", "识别到转人工意图，正在为您接入人工客服");
        return m;
    }

    private static Map<String, Object> zeroUsage() {
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("promptTokens", 0);
        usage.put("completionTokens", 0);
        usage.put("totalTokens", 0);
        return usage;
    }

    private static ChatQuery queryOf(ChatCommand cmd) {
        return new ChatQuery(cmd.question(), cmd.typeId(), cmd.category(), cmd.accessScope(), cmd.topK(), cmd.useRag());
    }

    private static String clearanceName(DocAccessScope scope) {
        if (scope == null) {
            return null;
        }
        if (scope.isUnrestricted()) {
            return null;
        }
        var highest = scope.highest();
        return highest == null ? null : highest.name();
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
}

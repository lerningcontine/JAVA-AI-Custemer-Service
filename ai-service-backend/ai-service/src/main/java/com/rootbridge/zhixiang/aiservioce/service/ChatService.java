package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.client.VllmClient;
import com.rootbridge.zhixiang.aiservioce.config.RagProperties;
import com.rootbridge.zhixiang.aiservioce.config.VllmProperties;
import com.rootbridge.zhixiang.aiservioce.security.DocAccessScope;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.repository.VectorStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * AI 智能客服对话编排（只做编排，不承担具体构建职责）：
 * <ol>
 *   <li>参数校验与范围归一（{@link ChatQuery}）；</li>
 *   <li>调用 {@link RetrievalService} 按访问范围检索（失败降级为无知识库回答）；</li>
 *   <li>委托 {@link RagContextBuilder} 构建参考资料 → {@link ChatPromptBuilder} 组装提示词；</li>
 *   <li>调用 vLLM（流式 / 非流式）并输出统一响应体。</li>
 * </ol>
 * 参考资料详情查询与权限校验由 {@link KnowledgeReferenceService} 负责。
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private static final int MAX_QUESTION_CHARS = 2000;

    private final RetrievalService retrieval;
    private final VllmClient vllm;
    private final RagProperties rag;
    private final VllmProperties vllmProperties;
    private final RagContextBuilder contextBuilder;
    private final ChatPromptBuilder promptBuilder;

    public ChatService(RetrievalService retrieval, VllmClient vllm, RagProperties rag,
                       VllmProperties vllmProperties, RagContextBuilder contextBuilder,
                       ChatPromptBuilder promptBuilder) {
        this.retrieval = retrieval;
        this.vllm = vllm;
        this.rag = rag;
        this.vllmProperties = vllmProperties;
        this.contextBuilder = contextBuilder;
        this.promptBuilder = promptBuilder;
    }

    /** 完成检索与提示词拼装后的对话上下文 */
    public record Prepared(String question,
                           List<Map<String, Object>> references,
                           List<Map<String, String>> messages,
                           int contextChars,
                           boolean ragEnabled,
                           boolean ragDegraded,
                           DocAccessScope accessScope,
                           int topK) {
        /** 兼容展示字段：本次可访问等级中的最高等级；空范围 / 不受限时为 null */
        public DataLevel clearance() {
            return accessScope == null ? null : accessScope.highest();
        }
    }

    /**
     * 第一步：按访问范围检索知识库 + 构建参考资料 + 拼装 messages。
     * 检索异常（向量 / 重排服务不可用）不中断整轮对话，降级为「不检索知识库」继续回答并标记 ragDegraded。
     */
    public Prepared prepare(ChatQuery query, List<Map<String, Object>> history) {
        String q = query.question() == null ? "" : query.question().trim();
        if (q.isEmpty()) {
            throw new IllegalArgumentException("请输入您的问题");
        }
        if (q.length() > MAX_QUESTION_CHARS) {
            throw new IllegalArgumentException("问题过长，请控制在 " + MAX_QUESTION_CHARS + " 字以内");
        }
        boolean ragEnabled = query.useRag() == null || query.useRag();
        int k = query.topK() == null ? rag.getTopK() : Math.max(1, Math.min(10, query.topK()));

        List<VectorStore.Hit> hits = List.of();
        boolean ragDegraded = false;
        if (ragEnabled) {
            try {
                hits = retrieval.search(q, query.typeId(), query.category(), query.accessScope(), k, true, null);
            } catch (RuntimeException e) {
                ragDegraded = true;
                log.warn("知识库检索失败，本次对话降级为无知识库回答：{}", e.getMessage());
            }
        }

        RagContextBuilder.RagContext context = contextBuilder.assemble(hits);
        List<Map<String, String>> messages = promptBuilder.build(q, history, ragEnabled, ragDegraded,
                context.contextText(), vllmProperties.getChat().getHistoryMaxMessages());
        return new Prepared(q, context.references(), messages, context.contextChars(), ragEnabled, ragDegraded,
                query.accessScope(), k);
    }

    /** 非流式回答 */
    public Map<String, Object> complete(Prepared prepared, Double temperature, Integer maxTokens) {
        VllmClient.ChatResult result = vllm.chat(prepared.messages(), temperature, maxTokens);
        return payload(prepared, result);
    }

    /** 流式回答：增量回调 onDelta */
    public VllmClient.ChatResult stream(Prepared prepared, Double temperature, Integer maxTokens,
                                        Consumer<String> onDelta) {
        return vllm.streamChat(prepared.messages(), temperature, maxTokens, onDelta);
    }

    /** 统一响应体：回答 + 引用来源 + 用量与耗时 */
    public Map<String, Object> payload(Prepared prepared, VllmClient.ChatResult result) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reply", result.content());
        data.put("model", result.model());
        data.put("finishReason", result.finishReason());
        data.put("latencyMs", result.elapsedMs());
        data.put("ragEnabled", prepared.ragEnabled());
        data.put("ragDegraded", prepared.ragDegraded());
        data.put("retrieved", prepared.references().size());
        data.put("contextChars", prepared.contextChars());
        data.put("clearance", clearanceName(prepared));
        data.put("topK", prepared.topK());
        data.put("references", prepared.references());
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("promptTokens", result.promptTokens());
        usage.put("completionTokens", result.completionTokens());
        usage.put("totalTokens", result.totalTokens());
        data.put("usage", usage);
        return data;
    }

    /** 回答生成中/完成时的统一元信息（SSE 的 meta / done 共用） */
    public Map<String, Object> meta(Prepared prepared) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("ragEnabled", prepared.ragEnabled());
        meta.put("ragDegraded", prepared.ragDegraded());
        meta.put("retrieved", prepared.references().size());
        meta.put("contextChars", prepared.contextChars());
        meta.put("clearance", clearanceName(prepared));
        meta.put("topK", prepared.topK());
        meta.put("references", prepared.references());
        return meta;
    }

    private static String clearanceName(Prepared prepared) {
        DataLevel clearance = prepared.clearance();
        return clearance == null ? null : clearance.name();
    }
}

package com.rootbridge.zhixiang.aiservioce.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.aiservioce.config.VllmProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * vLLM OpenAI 兼容接口客户端。
 * <p>chat 对应 /v1/chat/completions（本机 Qwen3.5-4B，生产同接口可换 Gemma 等）；
 * embed 对应 /v1/embeddings（BAAI/bge-m3，固定 1024 维）。
 * 注意：bge-m3 不支持 Matryoshka 维度截断，请求中不得传 dimensions 字段。</p>
 */
@Component
public class VllmClient {

    private final VllmProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient chatClient;
    private final RestClient embedClient;
    /** 轻量探活客户端：/v1/models 用短超时，避免拖慢健康检查 */
    private final RestClient chatProbeClient;
    private final HttpClient streamHttpClient;

    public VllmClient(VllmProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.chatClient = buildClient(properties.getChat().getBaseUrl(), properties.getChat().getApiKey(),
                properties.getChat().getConnectTimeout(), properties.getChat().getReadTimeout());
        this.embedClient = buildClient(properties.getEmbed().getBaseUrl(), properties.getEmbed().getApiKey(),
                properties.getEmbed().getConnectTimeout(), properties.getEmbed().getReadTimeout());
        this.chatProbeClient = buildClient(properties.getChat().getBaseUrl(), properties.getChat().getApiKey(),
                Duration.ofSeconds(2), Duration.ofSeconds(2));
        this.streamHttpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getChat().getConnectTimeout())
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    private static RestClient buildClient(String baseUrl, String apiKey,
                                          Duration connectTimeout, Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        if (apiKey != null && !apiKey.isBlank()) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
        }
        return builder.build();
    }

    /** 一次对话调用的结果（非流式 / 流式共用） */
    public record ChatResult(String content, String model, String finishReason,
                             Integer promptTokens, Integer completionTokens, Integer totalTokens,
                             long elapsedMs) {}

    /** 对话模型名称（配置值） */
    public String chatModel() {
        return properties.getChat().getModel();
    }

    /** 单轮问答：systemPrompt 可为空字符串（保留旧调用方式） */
    public String chat(String systemPrompt, String userPrompt) {
        List<Map<String, String>> messages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            messages.add(Map.of("role", "system", "content", systemPrompt));
        }
        messages.add(Map.of("role", "user", "content", userPrompt == null ? "" : userPrompt));
        return chat(messages, null, null).content();
    }

    /** 多轮对话（非流式）：messages 为 OpenAI 格式 [{role, content}] */
    public ChatResult chat(List<Map<String, String>> messages, Double temperature, Integer maxTokens) {
        VllmProperties.Chat cfg = properties.getChat();
        long begin = System.currentTimeMillis();
        Map<String, Object> body = buildChatBody(messages, temperature, maxTokens);
        body.put("stream", false);

        JsonNode response = post("/v1/chat/completions", body, chatClient);
        JsonNode choice = response.path("choices").path(0);
        String content = choice.path("message").path("content").asText(null);
        if (content == null || content.isBlank()) {
            throw new VllmException("vLLM 未返回有效回答内容（可能仅返回 thinking 内容，或 max_tokens 过小）");
        }
        return new ChatResult(
                content,
                response.path("model").asText(cfg.getModel()),
                textOrNull(choice.get("finish_reason")),
                intOrNull(response.path("usage").get("prompt_tokens")),
                intOrNull(response.path("usage").get("completion_tokens")),
                intOrNull(response.path("usage").get("total_tokens")),
                System.currentTimeMillis() - begin);
    }

    /**
     * 多轮对话（流式，OpenAI SSE）：每收到一段增量文本即回调 onDelta。
     * 返回完整回答与 token 用量。客户端断开时由 onDelta 抛出运行时异常中止读取。
     */
    public ChatResult streamChat(List<Map<String, String>> messages, Double temperature, Integer maxTokens,
                                 Consumer<String> onDelta) {
        VllmProperties.Chat cfg = properties.getChat();
        long begin = System.currentTimeMillis();
        Map<String, Object> body = buildChatBody(messages, temperature, maxTokens);
        body.put("stream", true);
        body.put("stream_options", Map.of("include_usage", true));

        String json;
        try {
            json = objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new VllmException("构造对话请求失败：" + e.getMessage());
        }
        HttpRequest.Builder rb = HttpRequest.newBuilder(
                        URI.create(trimTrailingSlash(cfg.getBaseUrl()) + "/v1/chat/completions"))
                .timeout(cfg.getReadTimeout() == null ? Duration.ofSeconds(120) : cfg.getReadTimeout())
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        if (cfg.getApiKey() != null && !cfg.getApiKey().isBlank()) {
            rb.header(HttpHeaders.AUTHORIZATION, "Bearer " + cfg.getApiKey());
        }

        HttpResponse<InputStream> response;
        try {
            response = streamHttpClient.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            throw new VllmException("对话模型连接失败（" + cfg.getBaseUrl() + "）：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new VllmException("对话请求被中断");
        }

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String detail = "";
            try (InputStream err = response.body()) {
                detail = StreamUtils.copyToString(err, StandardCharsets.UTF_8);
            } catch (IOException ignore) {
                // ignore
            }
            if (detail.length() > 500) {
                detail = detail.substring(0, 500);
            }
            throw new VllmException("HTTP " + response.statusCode() + (detail.isBlank() ? "" : "：" + detail));
        }

        StringBuilder full = new StringBuilder();
        String model = cfg.getModel();
        String finishReason = null;
        Integer promptTokens = null;
        Integer completionTokens = null;
        Integer totalTokens = null;

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;
                }
                String payload = line.substring(5).trim();
                if (payload.isEmpty()) {
                    continue;
                }
                if ("[DONE]".equals(payload)) {
                    break;
                }
                JsonNode node = objectMapper.readTree(payload);
                if (node.has("error") && !node.get("error").isNull()) {
                    throw new VllmException("vLLM 流式返回错误：" + node.get("error").path("message").asText(payload));
                }
                if (node.has("model") && node.get("model").isTextual() && !node.get("model").asText().isBlank()) {
                    model = node.get("model").asText();
                }
                if (node.has("usage") && node.get("usage").isObject()) {
                    JsonNode usage = node.get("usage");
                    promptTokens = intOrNull(usage.get("prompt_tokens"));
                    completionTokens = intOrNull(usage.get("completion_tokens"));
                    totalTokens = intOrNull(usage.get("total_tokens"));
                }
                JsonNode choice = node.path("choices").path(0);
                String delta = choice.path("delta").path("content").asText("");
                if (!delta.isEmpty()) {
                    full.append(delta);
                    onDelta.accept(delta);
                }
                String fr = textOrNull(choice.get("finish_reason"));
                if (fr != null) {
                    finishReason = fr;
                }
            }
        } catch (IOException e) {
            throw new VllmException("读取 vLLM 流式响应失败：" + e.getMessage());
        }

        String content = full.toString();
        if (content.isBlank()) {
            throw new VllmException("vLLM 未返回有效回答内容（可能仅返回 thinking 内容，或 max_tokens 过小）");
        }
        return new ChatResult(content, model, finishReason, promptTokens, completionTokens, totalTokens,
                System.currentTimeMillis() - begin);
    }

    private Map<String, Object> buildChatBody(List<Map<String, String>> messages, Double temperature, Integer maxTokens) {
        VllmProperties.Chat cfg = properties.getChat();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.getModel());
        body.put("temperature", temperature == null ? cfg.getTemperature() : temperature);
        body.put("max_tokens", maxTokens == null ? cfg.getMaxTokens() : maxTokens);
        // Qwen3.5 默认开启 thinking，思考内容会占用 max_tokens 导致 content 被截断或为空
        body.put("chat_template_kwargs", Map.of("enable_thinking", cfg.isEnableThinking()));
        body.put("messages", messages == null ? List.of() : messages);
        return body;
    }

    /** 探测对话模型是否就绪：GET /v1/models（短超时）；失败抛出 VllmException */
    public List<String> listChatModels() {
        try {
            JsonNode resp = chatProbeClient.get().uri("/v1/models").retrieve().body(JsonNode.class);
            List<String> ids = new ArrayList<>();
            JsonNode data = resp == null ? null : resp.path("data");
            if (data != null && data.isArray()) {
                for (JsonNode item : data) {
                    String id = item.path("id").asText("");
                    if (!id.isBlank()) {
                        ids.add(id);
                    }
                }
            }
            return ids;
        } catch (Exception e) {
            throw new VllmException("对话模型服务不可达（" + properties.getChat().getBaseUrl() + "）：" + rootMessage(e));
        }
    }

    /** 批量向量化，返回顺序与输入 texts 一致；校验 bge-m3 输出为 1024 维 */
    public List<float[]> embed(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        VllmProperties.Embed cfg = properties.getEmbed();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.getModel());
        body.put("input", texts);
        body.put("encoding_format", "float");
        // 刻意不传 dimensions：bge-m3 非 Matryoshka 模型，传该参数会返回 400

        JsonNode response = post("/v1/embeddings", body, embedClient);
        JsonNode data = response.path("data");
        if (!data.isArray()) {
            throw new VllmException("vLLM 向量接口返回格式异常：缺少 data 数组");
        }
        float[][] vectors = new float[data.size()][];
        for (JsonNode item : data) {
            int index = item.path("index").asInt(-1);
            JsonNode embedding = item.path("embedding");
            if (index < 0 || index >= data.size() || !embedding.isArray()) {
                throw new VllmException("vLLM 向量接口返回格式异常：index 或 embedding 缺失");
            }
            if (embedding.size() != cfg.getExpectedDimension()) {
                throw new VllmException("向量维度不匹配：期望 " + cfg.getExpectedDimension()
                        + "，实际 " + embedding.size() + "，请确认嵌入模型与 Milvus Collection 一致");
            }
            float[] vector = new float[embedding.size()];
            for (int i = 0; i < embedding.size(); i++) {
                vector[i] = (float) embedding.get(i).asDouble();
            }
            vectors[index] = vector;
        }
        return Arrays.asList(vectors);
    }

    /** 重排单次请求最多携带的候选文档数：避免一次把 50 篇候选全部送进编码器导致 Metal OOM */
    private static final int RERANK_BATCH_SIZE = 16;

    /** 重排：返回与 documents 顺序一致的 relevance_score（内部按批请求，结果顺序不变） */
    public List<Double> rerank(String query, List<String> documents) {
        if (documents == null || documents.isEmpty()) {
            return List.of();
        }
        double[] scores = new double[documents.size()];
        for (int from = 0; from < documents.size(); from += RERANK_BATCH_SIZE) {
            int to = Math.min(from + RERANK_BATCH_SIZE, documents.size());
            List<String> part = documents.subList(from, to);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", properties.getEmbed().getRerankModel());
            body.put("query", query);
            body.put("documents", part);
            JsonNode data = post("/v1/rerank", body, embedClient).path("results");
            if (!data.isArray()) {
                throw new VllmException("vLLM 重排接口返回格式异常：缺少 results 数组");
            }
            for (JsonNode item : data) {
                int index = item.path("index").asInt(-1);
                if (index >= 0 && index < part.size()) {
                    scores[from + index] = item.path("relevance_score").asDouble(0.0);
                }
            }
        }
        List<Double> result = new ArrayList<>(scores.length);
        for (double s : scores) {
            result.add(s);
        }
        return result;
    }

    /** Token 预检：vLLM /tokenize 使用 prompt 字段，返回 count */
    public int tokenize(String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getEmbed().getModel());
        body.put("prompt", text);
        JsonNode resp = post("/tokenize", body, embedClient);
        return resp.path("count").asInt(-1);
    }

    /** 成对打分：/v1/score，text_1 为单串，text_2 为候选数组 */
    public List<Double> score(String text1, List<String> text2) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getEmbed().getModel());
        body.put("text_1", text1);
        body.put("text_2", text2);
        JsonNode data = post("/v1/score", body, embedClient).path("data");
        List<Double> scores = new ArrayList<>();
        if (data.isArray()) {
            for (JsonNode item : data) {
                scores.add(item.path("score").asDouble(0.0));
            }
        }
        return scores;
    }

    private JsonNode post(String uri, Map<String, Object> body, RestClient client) {
        try {
            return client.post()
                    .uri(uri)
                    .body(body)
                    .retrieve()
                    .onStatus(status -> status.isError(), (request, response) -> {
                        String detail;
                        try {
                            detail = StreamUtils.copyToString(response.getBody(), StandardCharsets.UTF_8);
                        } catch (IOException e) {
                            detail = "";
                        }
                        if (detail.length() > 500) {
                            detail = detail.substring(0, 500);
                        }
                        throw new VllmException("向量/重排服务请求失败 HTTP " + response.getStatusCode().value()
                                + (detail == null || detail.isBlank() ? "" : "：" + detail));
                    })
                    .body(JsonNode.class);
        } catch (VllmException e) {
            throw e;
        } catch (RestClientException e) {
            boolean embedCall = client == embedClient;
            String baseUrl = embedCall ? properties.getEmbed().getBaseUrl() : properties.getChat().getBaseUrl();
            String kind = embedCall ? "向量服务" : "对话模型";
            throw new VllmException(kind + "连接失败（" + baseUrl + "）：" + rootMessage(e));
        }
    }

    private static String textOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText(null);
    }

    private static Integer intOrNull(JsonNode node) {
        return node == null || node.isNull() || !node.isNumber() ? null : node.asInt();
    }

    private static String trimTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    public static class VllmException extends RuntimeException {
        public VllmException(String message) {
            super(message);
        }
    }
}

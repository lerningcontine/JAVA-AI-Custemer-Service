package com.rootbridge.zhixiang.aiservioce.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** vLLM 推理服务连接配置，对应 application-vllm.yaml 的 vllm.* */
@ConfigurationProperties(prefix = "vllm")
public class VllmProperties {

    private final Chat chat = new Chat();
    private final Embed embed = new Embed();

    public Chat getChat() {
        return chat;
    }

    public Embed getEmbed() {
        return embed;
    }

    public static class Chat {
        private String baseUrl = "http://127.0.0.1:8000";
        private String model = "qwen3.5-4b";
        private String apiKey = "";
        private double temperature = 0.2;
        private int maxTokens = 1024;
        /** Qwen3.5 默认开启 thinking，会占满非流式回复的 max_tokens，业务问答需关闭 */
        private boolean enableThinking = false;
        /** 智能客服多轮对话最多携带的历史消息条数（user/assistant 各算一条） */
        private int historyMaxMessages = 12;
        private Duration connectTimeout = Duration.ofSeconds(5);
        private Duration readTimeout = Duration.ofSeconds(120);

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public double getTemperature() {
            return temperature;
        }

        public void setTemperature(double temperature) {
            this.temperature = temperature;
        }

        public int getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(int maxTokens) {
            this.maxTokens = maxTokens;
        }

        public boolean isEnableThinking() {
            return enableThinking;
        }

        public void setEnableThinking(boolean enableThinking) {
            this.enableThinking = enableThinking;
        }

        public int getHistoryMaxMessages() {
            return historyMaxMessages;
        }

        public void setHistoryMaxMessages(int historyMaxMessages) {
            this.historyMaxMessages = historyMaxMessages;
        }

        public Duration getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public Duration getReadTimeout() {
            return readTimeout;
        }

        public void setReadTimeout(Duration readTimeout) {
            this.readTimeout = readTimeout;
        }
    }

    public static class Embed {
        private String baseUrl = "https://api.siliconflow.cn";
        private String model = "BAAI/bge-m3";
        /** 重排模型：与向量模型解耦（硅基流动为 BAAI/bge-reranker-v2-m3，本地 vLLM 与向量共用） */
        private String rerankModel = "BAAI/bge-reranker-v2-m3";
        private String apiKey = "";
        /** 远端 OpenAI 兼容服务是否提供 vLLM 专属的 /tokenize 预检端点（硅基流动不提供，改用字符长度保守估算） */
        private boolean tokenizeSupported = false;
        private int expectedDimension = 1024;
        private Duration connectTimeout = Duration.ofSeconds(5);
        private Duration readTimeout = Duration.ofSeconds(60);

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getRerankModel() {
            return rerankModel;
        }

        public void setRerankModel(String rerankModel) {
            this.rerankModel = rerankModel;
        }

        public boolean isTokenizeSupported() {
            return tokenizeSupported;
        }

        public void setTokenizeSupported(boolean tokenizeSupported) {
            this.tokenizeSupported = tokenizeSupported;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public int getExpectedDimension() {
            return expectedDimension;
        }

        public void setExpectedDimension(int expectedDimension) {
            this.expectedDimension = expectedDimension;
        }

        public Duration getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public Duration getReadTimeout() {
            return readTimeout;
        }

        public void setReadTimeout(Duration readTimeout) {
            this.readTimeout = readTimeout;
        }
    }
}

package com.rootbridge.zhixiang.aiservioce.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** 向量知识库使用参数，对应 application-vllm.yaml 的 rag.* */
@ConfigurationProperties(prefix = "rag")
public class RagProperties {

    private int batchSize = 32;
    private int topK = 5;
    private int candidateLimit = 50;
    private double scoreThreshold = 0.35;
    private int maxInputTokens = 8192;
    private boolean normalize = true;
    private String authBaseUrl = "http://127.0.0.1:8010";
    private List<String> allowedRoles = List.of("ROLE_ADMIN", "ROLE_MANAGER");
    /** 允许的业务文件类型（分类），首次启动时作为内置知识类型写入类型仓储 */
    private List<String> categories = List.of("军工", "个人资料", "公司资料");
    /** 知识类型与（内存版）向量快照目录；Milvus 模式下仅用于知识类型 JSON 与旧数据迁移 */
    private String dataDir = "";
    /** Milvus 向量库配置；enabled=false 时使用进程内实现 */
    private Milvus milvus = new Milvus();

    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int v) { batchSize = v; }
    public int getTopK() { return topK; }
    public void setTopK(int v) { topK = v; }
    public int getCandidateLimit() { return candidateLimit; }
    public void setCandidateLimit(int v) { candidateLimit = v; }
    public double getScoreThreshold() { return scoreThreshold; }
    public void setScoreThreshold(double v) { scoreThreshold = v; }
    public int getMaxInputTokens() { return maxInputTokens; }
    public void setMaxInputTokens(int v) { maxInputTokens = v; }
    public boolean isNormalize() { return normalize; }
    public void setNormalize(boolean v) { normalize = v; }
    public String getAuthBaseUrl() { return authBaseUrl; }
    public void setAuthBaseUrl(String v) { authBaseUrl = v; }
    public List<String> getAllowedRoles() { return allowedRoles; }
    public void setAllowedRoles(List<String> v) { allowedRoles = v; }
    public List<String> getCategories() { return categories; }
    public void setCategories(List<String> v) { categories = v; }
    public String getDataDir() { return dataDir; }
    public void setDataDir(String v) { dataDir = v; }
    public Milvus getMilvus() { return milvus; }
    public void setMilvus(Milvus v) { milvus = v; }

    /** rag.milvus.* */
    public static class Milvus {
        /** 是否启用 Milvus 作为向量库；false 时退回进程内实现（InMemoryVectorStore） */
        private boolean enabled = false;
        /** Milvus 地址，如 http://127.0.0.1:19530 */
        private String uri = "http://127.0.0.1:19530";
        /** 鉴权 token（Milvus 未开启鉴权时留空；格式 username:password 或 API Key） */
        private String token = "";
        private String database = "default";
        /** 切块集合名 */
        private String collection = "ai_knowledge_chunks";
        /** 向量维度，与 bge-m3 的 1024 保持一致 */
        private int dimension = 1024;
        /** 连接超时（毫秒） */
        private long connectTimeoutMs = 10000;
        /** 启动时若连接失败的重试次数与间隔（毫秒） */
        private int connectRetries = 5;
        private long connectRetryIntervalMs = 2000;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { enabled = v; }
        public String getUri() { return uri; }
        public void setUri(String v) { uri = v; }
        public String getToken() { return token; }
        public void setToken(String v) { token = v; }
        public String getDatabase() { return database; }
        public void setDatabase(String v) { database = v; }
        public String getCollection() { return collection; }
        public void setCollection(String v) { collection = v; }
        public int getDimension() { return dimension; }
        public void setDimension(int v) { dimension = v; }
        public long getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(long v) { connectTimeoutMs = v; }
        public int getConnectRetries() { return connectRetries; }
        public void setConnectRetries(int v) { connectRetries = v; }
        public long getConnectRetryIntervalMs() { return connectRetryIntervalMs; }
        public void setConnectRetryIntervalMs(long v) { connectRetryIntervalMs = v; }
    }
}

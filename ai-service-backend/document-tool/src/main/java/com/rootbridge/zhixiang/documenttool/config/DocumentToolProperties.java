package com.rootbridge.zhixiang.documenttool.config;

import com.rootbridge.zhixiang.documenttool.chunker.ChunkStrategy;
import com.rootbridge.zhixiang.documenttool.service.ProcessMode;
import java.util.ArrayList;
import java.util.List;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 内部工具服务配置，对应 application.yaml 中的 document-tool.* */
@Data
@ConfigurationProperties(prefix = "document-tool")
public class DocumentToolProperties {

    private long maxFileSize = 20 * 1024 * 1024L;
    private ProcessMode defaultMode = ProcessMode.EXTRACT_AND_CHUNK;
    private ChunkStrategy defaultStrategy = ChunkStrategy.RECURSIVE_SYMBOL;
    private int defaultChunkSize = 500;
    private int defaultChunkOverlap = 50;
    private int minChunkSize = 50;
    private int maxChunkSize = 10000;
    private List<String> separators = new ArrayList<>(List.of("\n\n", "\n", "。", "！", "？", "；", "，", ". ", ".", " ", ""));
    private boolean defaultNormalize = true;
    private boolean defaultIncludeFullText = false;

    private Auth auth = new Auth();

    @Data
    public static class Auth {
        private String baseUrl = "http://localhost:8010";
        private List<String> allowedRoles = new ArrayList<>(List.of("ROLE_ADMIN", "ROLE_MANAGER"));
        /** 调用权限服务核验角色的连接超时（毫秒） */
        private int connectTimeoutMs = 3000;
        /** 读取超时（毫秒）：避免权限服务被拖慢时提取请求无限挂起 */
        private int readTimeoutMs = 5000;
    }
}

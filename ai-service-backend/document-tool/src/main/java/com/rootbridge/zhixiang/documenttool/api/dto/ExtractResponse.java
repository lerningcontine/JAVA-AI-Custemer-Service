package com.rootbridge.zhixiang.documenttool.api.dto;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ExtractResponse {

    private String fileName;
    private String fileType;
    private long sizeBytes;
    private String extractor;
    private String mode;
    private String strategy;
    private int charCount;
    private int blockCount;
    private int chunkSize;
    private int chunkOverlap;
    private List<String> separators;
    private boolean normalized;
    private int chunkCount;
    private List<ChunkVO> chunks;
    private String fullText;
    private List<String> warnings;
    private long elapsedMs;

    @Data
    @AllArgsConstructor
    public static class ChunkVO {
        private int index;
        private int start;
        private int end;
        private int length;
        private String text;
    }
}

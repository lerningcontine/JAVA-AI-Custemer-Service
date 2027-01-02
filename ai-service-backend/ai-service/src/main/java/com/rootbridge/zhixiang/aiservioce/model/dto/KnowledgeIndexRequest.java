package com.rootbridge.zhixiang.aiservioce.model.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** 知识入库请求体（POST /api/knowledge/index）：直接插入的整块或切块结果均可 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class KnowledgeIndexRequest {

    public String typeId;
    public String category;
    public String title;
    public String remark;
    public String fileType;
    public String strategy;
    public Integer chunkSize;
    public Integer chunkOverlap;
    public String archiveId;
    /** 默认 true：同一 archiveId 重新入库先清旧切块 */
    public Boolean replace;
    public List<Chunk> chunks;

    /** 单个切块 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Chunk {
        public Integer index;
        public Integer start;
        public Integer end;
        public Integer length;
        public String text;
    }
}

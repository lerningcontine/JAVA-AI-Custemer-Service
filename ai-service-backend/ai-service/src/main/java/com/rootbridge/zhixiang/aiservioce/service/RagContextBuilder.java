package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeChunk;
import com.rootbridge.zhixiang.aiservioce.repository.VectorStore;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RAG 上下文构建器：把检索命中的切块组装成「提示词参考片段 + 前端引用列表」，
 * 负责单条 / 总字数上限与摘录规则；不依赖检索、模型或会话存储。
 */
@Component
public class RagContextBuilder {

    /** 单条参考知识进入提示词 / 返回 content 的最大字数（大文档整篇入库时保留完整内容，避免被截断） */
    private static final int MAX_REF_CONTENT_CHARS = 6000;
    /** 参考资料总字数上限（同一轮可携带多篇较完整的资料） */
    private static final int MAX_CONTEXT_CHARS = 8000;
    private static final int EXCERPT_CHARS = 200;

    /**
     * @param references   前端展示与历史落库用的引用元信息（含编号、评分、摘录、内容）
     * @param contextText  拼入 system prompt 的【参考资料】正文
     * @param contextChars 参考资料字符数
     */
    public record RagContext(List<Map<String, Object>> references, String contextText, int contextChars) {
    }

    public RagContext assemble(List<VectorStore.Hit> hits) {
        List<Map<String, Object>> references = new ArrayList<>();
        StringBuilder context = new StringBuilder();
        int contextChars = 0;
        if (hits != null) {
            for (VectorStore.Hit hit : hits) {
                KnowledgeChunk c = hit.chunk();
                String content = c.content();
                if (content == null || content.isBlank()) {
                    continue;
                }
                int no = references.size() + 1;
                String entry = "[" + no + "] 标题：《" + Texts.safe(c.title()) + "》｜类型：" + Texts.safe(c.category())
                        + "｜片段：" + Texts.clip(content, MAX_REF_CONTENT_CHARS) + "\n";
                if (contextChars > 0 && contextChars + entry.length() > MAX_CONTEXT_CHARS) {
                    break;
                }
                context.append(entry);
                contextChars += entry.length();
                references.add(reference(no, c, content, hit.score()));
            }
        }
        return new RagContext(List.copyOf(references), context.toString(), contextChars);
    }

    private static Map<String, Object> reference(int no, KnowledgeChunk c, String content, double score) {
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("index", no);
        ref.put("chunkId", c.chunkId());
        ref.put("archiveId", c.archiveId());
        ref.put("title", Texts.safe(c.title()));
        ref.put("category", Texts.safe(c.category()));
        ref.put("typeId", c.typeId());
        ref.put("level", c.level());
        ref.put("levelLabel", DataLevel.fromStored(c.level()).label());
        ref.put("fileType", c.fileType());
        ref.put("chunkIndex", c.index());
        ref.put("score", Math.round(score * 10000d) / 10000d);
        ref.put("excerpt", Texts.clip(content.replaceAll("\\s+", " ").trim(), EXCERPT_CHARS));
        ref.put("content", Texts.clip(content, MAX_REF_CONTENT_CHARS));
        ref.put("contentLength", content.length());
        ref.put("truncated", content.length() > MAX_REF_CONTENT_CHARS);
        return ref;
    }
}

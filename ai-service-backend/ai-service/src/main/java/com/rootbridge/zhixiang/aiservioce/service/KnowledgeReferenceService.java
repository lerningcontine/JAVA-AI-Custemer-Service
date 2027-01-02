package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.security.DocAccessScope;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeChunk;
import com.rootbridge.zhixiang.aiservioce.repository.VectorStore;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 参考知识详情查询：按 chunkId 返回完整内容与全部元信息（供前端点击引用时展示）。
 * 访问控制以 {@link DocAccessScope} 的等级集合精确判定，不再用「最高等级」层级推断，
 * 避免非连续集合（如 [L1, L4]）被放大成 L1~L4 而越权查看 L2/L3。
 */
@Service
public class KnowledgeReferenceService {

    private final VectorStore store;

    public KnowledgeReferenceService(VectorStore store) {
        this.store = store;
    }

    public Map<String, Object> detail(String chunkId, DocAccessScope scope) {
        if (chunkId == null || chunkId.isBlank()) {
            throw new IllegalArgumentException("chunkId 不能为空");
        }
        KnowledgeChunk c = store.findById(chunkId.trim());
        if (c == null) {
            throw new IllegalArgumentException("该参考知识不存在或已被删除");
        }
        DataLevel docLevel = DataLevel.fromStored(c.level());
        if (scope == null || !scope.permits(docLevel)) {
            throw new SecurityException("当前账号无权查看密级为 " + docLevel.name() + "（" + docLevel.label() + "）的资料");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("chunkId", c.chunkId());
        m.put("archiveId", c.archiveId());
        m.put("title", Texts.safe(c.title()));
        m.put("typeId", c.typeId());
        m.put("category", Texts.safe(c.category()));
        m.put("level", docLevel.name());
        m.put("levelLabel", docLevel.label());
        m.put("remark", Texts.safe(c.remark()));
        m.put("fileType", Texts.safe(c.fileType()));
        m.put("chunkIndex", c.index());
        m.put("start", c.start());
        m.put("end", c.end());
        m.put("length", c.length() == null ? (c.content() == null ? 0 : c.content().length()) : c.length());
        m.put("contentLength", c.content() == null ? 0 : c.content().length());
        m.put("content", Texts.safe(c.content()));
        m.put("strategy", Texts.safe(c.strategy()));
        m.put("chunkSize", c.chunkSize());
        m.put("chunkOverlap", c.chunkOverlap());
        m.put("model", Texts.safe(c.model()));
        m.put("dimension", c.dimension());
        m.put("createdAt", c.createdAt());
        return m;
    }
}

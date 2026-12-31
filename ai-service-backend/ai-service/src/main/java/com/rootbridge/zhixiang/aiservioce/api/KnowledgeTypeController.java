package com.rootbridge.zhixiang.aiservioce.api;

import com.rootbridge.zhixiang.aiservioce.service.KnowledgeCatalogService;
import com.rootbridge.zhixiang.aiservioce.service.RetrievalSettings;
import com.rootbridge.zhixiang.aiservioce.vector.DataLevel;
import com.rootbridge.zhixiang.aiservioce.vector.KnowledgeType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RAG 知识管理：知识类型（一级分组）的创建 / 重命名 / 删除，以及类型下文档列表。
 * 经网关 /user-serv/ai-serv/** 鉴权 + AdminRoleFilter 角色核验（仅超级管理员 / 管理员）。
 */
@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeTypeController {

    private final KnowledgeCatalogService catalog;
    private final RetrievalSettings retrievalSettings;

    public KnowledgeTypeController(KnowledgeCatalogService catalog, RetrievalSettings retrievalSettings) {
        this.catalog = catalog;
        this.retrievalSettings = retrievalSettings;
    }

    /** 类型列表（含每类文档数 / 切块数） */
    @GetMapping("/types")
    public ApiResponse<Map<String, Object>> types() {
        return ApiResponse.ok(catalog.typesPayload());
    }

    /** 新建类型（可指定资料等级 L1~L4，默认 L4；其下文档继承该等级） */
    @PostMapping("/types")
    public ApiResponse<Map<String, Object>> createType(@RequestBody Map<String, Object> body) {
        KnowledgeType t = catalog.createType(str(body.get("name")), str(body.get("description")),
                level(body.get("level")));
        return ApiResponse.ok(catalog.typeView(t.id()));
    }

    /** 编辑类型（名称 / 描述 / 资料等级 L1~L4）；改名同步刷新其下切块类型名，改等级同步刷新其下全部切块的 level */
    @PutMapping("/types/{id}")
    public ApiResponse<Map<String, Object>> updateType(@PathVariable String id,
                                                       @RequestBody Map<String, Object> body) {
        return ApiResponse.ok(catalog.updateType(id,
                body.containsKey("name") ? str(body.get("name")) : null,
                body.containsKey("description") ? str(body.get("description")) : null,
                body.containsKey("level") ? level(body.get("level")) : null));
    }

    /** 删除类型（级联删除其下所有文档切块） */
    @DeleteMapping("/types/{id}")
    public ApiResponse<Map<String, Object>> deleteType(@PathVariable String id) {
        return ApiResponse.ok(catalog.deleteType(id));
    }

    /** 类型下的文档列表（按 archive 聚合切块） */
    @GetMapping("/archives")
    public ApiResponse<Map<String, Object>> archives(@RequestParam(required = false) String typeId) {
        List<Map<String, Object>> archives = catalog.archives(typeId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("typeId", typeId);
        data.put("total", archives.size());
        data.put("archives", archives);
        return ApiResponse.ok(data);
    }

    /** 检索阈值设置：低于阈值的检索结果会被过滤（作用于检索测试与 AI 智能客服引用） */
    @GetMapping("/retrieval-settings")
    public ApiResponse<Map<String, Object>> retrievalSettings() {
        return ApiResponse.ok(retrievalSettingsView());
    }

    /** 更新检索阈值（0~1，持久化到 rag.data-dir/retrieval-settings.json，立即生效） */
    @PutMapping("/retrieval-settings")
    public ApiResponse<Map<String, Object>> updateRetrievalSettings(@RequestBody Map<String, Object> body) {
        Object raw = body == null ? null : body.get("scoreThreshold");
        if (raw == null) {
            throw new IllegalArgumentException("scoreThreshold 必填");
        }
        double value;
        try {
            value = raw instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("检索阈值必须是数字");
        }
        retrievalSettings.update(value);
        return ApiResponse.ok(retrievalSettingsView());
    }

    private Map<String, Object> retrievalSettingsView() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("scoreThreshold", retrievalSettings.getScoreThreshold());
        m.put("defaultScoreThreshold", retrievalSettings.getDefaultThreshold());
        m.put("min", 0.0);
        m.put("max", 1.0);
        return m;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    /** 解析知识类型资料等级：L1 ~ L4（忽略大小写、去空白）；null/空 返回 null（新建默认 L4 / 编辑不修改），非法值 400 */
    private static DataLevel level(Object raw) {
        return DataLevel.parseNullable(raw == null ? null : String.valueOf(raw));
    }
}

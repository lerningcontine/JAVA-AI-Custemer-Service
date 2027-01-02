package com.rootbridge.zhixiang.aiservioce.controller;

import com.rootbridge.zhixiang.aiservioce.common.ApiResponse;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeType;
import com.rootbridge.zhixiang.aiservioce.model.dto.KnowledgeTypeRequest;
import com.rootbridge.zhixiang.aiservioce.model.dto.RetrievalSettingsRequest;
import com.rootbridge.zhixiang.aiservioce.service.KnowledgeCatalogService;
import com.rootbridge.zhixiang.aiservioce.service.RetrievalSettings;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * RAG 知识管理：知识类型（一级分组）的增删改查、类型下文档列表与检索阈值设置。
 * 经网关 /user-serv/ai-serv/** 鉴权 + AdminRoleFilter 角色核验（仅超级管理员 / 管理员）。
 * 仅负责 HTTP 参数绑定与响应封装，业务逻辑在 service 层。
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
    public ApiResponse<Map<String, Object>> createType(@RequestBody KnowledgeTypeRequest body) {
        KnowledgeType t = catalog.createType(body.name, body.description, DataLevel.parseNullable(body.level));
        return ApiResponse.ok(catalog.typeView(t.id()));
    }

    /** 编辑类型（名称 / 描述 / 资料等级 L1~L4）；改名同步刷新其下切块类型名，改等级同步刷新其下全部切块的 level */
    @PutMapping("/types/{id}")
    public ApiResponse<Map<String, Object>> updateType(@PathVariable String id,
                                                       @RequestBody KnowledgeTypeRequest body) {
        return ApiResponse.ok(catalog.updateType(id, body.name, body.description,
                DataLevel.parseNullable(body.level)));
    }

    /** 删除类型（级联删除其下所有文档切块） */
    @DeleteMapping("/types/{id}")
    public ApiResponse<Map<String, Object>> deleteType(@PathVariable String id) {
        return ApiResponse.ok(catalog.deleteType(id));
    }

    /** 类型下的文档列表（按 archive 聚合切块） */
    @GetMapping("/archives")
    public ApiResponse<Map<String, Object>> archives(@RequestParam(required = false) String typeId) {
        return ApiResponse.ok(catalog.archivesPayload(typeId));
    }

    /** 检索阈值设置：低于阈值的检索结果会被过滤（作用于检索测试与 AI 智能客服引用） */
    @GetMapping("/retrieval-settings")
    public ApiResponse<Map<String, Object>> retrievalSettings() {
        return ApiResponse.ok(retrievalSettings.view());
    }

    /** 更新检索阈值（0~1，持久化到 rag.data-dir/retrieval-settings.json，立即生效） */
    @PutMapping("/retrieval-settings")
    public ApiResponse<Map<String, Object>> updateRetrievalSettings(
            @RequestBody(required = false) RetrievalSettingsRequest body) {
        return ApiResponse.ok(retrievalSettings.updateView(body == null ? null : body.scoreThreshold));
    }
}

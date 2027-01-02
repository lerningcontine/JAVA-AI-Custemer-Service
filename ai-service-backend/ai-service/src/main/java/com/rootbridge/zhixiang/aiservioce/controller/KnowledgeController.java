package com.rootbridge.zhixiang.aiservioce.controller;

import com.rootbridge.zhixiang.aiservioce.common.ApiResponse;
import com.rootbridge.zhixiang.aiservioce.model.dto.EmbedRequest;
import com.rootbridge.zhixiang.aiservioce.model.dto.KnowledgeIndexRequest;
import com.rootbridge.zhixiang.aiservioce.model.dto.KnowledgeSearchRequest;
import com.rootbridge.zhixiang.aiservioce.model.dto.RerankRequest;
import com.rootbridge.zhixiang.aiservioce.service.EmbeddingService;
import com.rootbridge.zhixiang.aiservioce.service.KnowledgeIndexService;
import com.rootbridge.zhixiang.aiservioce.service.KnowledgeSearchService;
import com.rootbridge.zhixiang.aiservioce.service.SystemStatusService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 向量知识库接口控制器（经网关 /user-serv/ai-serv/** 鉴权 + AdminRoleFilter 角色核验）。
 * 仅负责 HTTP 参数绑定与响应封装，业务逻辑在 service 层：
 * <ul>
 *   <li>{@code POST   /api/knowledge/index}          内容入库 → KnowledgeIndexService</li>
 *   <li>{@code GET    /api/knowledge/list}           切块列表 → KnowledgeIndexService</li>
 *   <li>{@code DELETE /api/knowledge/archive/{id}}   删除文档切块 → KnowledgeIndexService</li>
 *   <li>{@code POST   /api/knowledge/search}         检索测试 → KnowledgeSearchService</li>
 *   <li>{@code POST   /api/embed}、{@code /api/rerank} 调试 → KnowledgeIndexService</li>
 *   <li>{@code GET    /api/health}、{@code /api/config} 状态与配置 → SystemStatusService</li>
 * </ul>
 * 知识类型的新建 / 编辑 / 删除见 {@link KnowledgeTypeController}。
 */
@RestController
@RequestMapping("/api")
public class KnowledgeController {

    private final KnowledgeIndexService indexService;
    private final KnowledgeSearchService searchService;
    private final SystemStatusService statusService;

    public KnowledgeController(KnowledgeIndexService indexService, KnowledgeSearchService searchService,
                               SystemStatusService statusService) {
        this.indexService = indexService;
        this.searchService = searchService;
        this.statusService = statusService;
    }

    /** 内容入库（直接插入的整块，或切块结果均可） */
    @PostMapping("/knowledge/index")
    public ApiResponse<Map<String, Object>> index(@RequestBody KnowledgeIndexRequest body) {
        return ApiResponse.ok(indexService.index(body));
    }

    /** 列出已入库切块及其元信息，可按 archiveId / typeId / category 过滤 */
    @GetMapping("/knowledge/list")
    public ApiResponse<Map<String, Object>> list(@RequestParam(required = false) String archiveId,
                                                 @RequestParam(required = false) String typeId,
                                                 @RequestParam(required = false) String category) {
        return ApiResponse.ok(indexService.list(archiveId, typeId, category));
    }

    /** 语义检索（管理端检索测试）：问题向量化 → COSINE 候选 → 可选重排 */
    @PostMapping("/knowledge/search")
    public ApiResponse<Map<String, Object>> search(@RequestBody KnowledgeSearchRequest body) {
        return ApiResponse.ok(searchService.search(body));
    }

    /** 删除某篇文档下的全部切块 */
    @DeleteMapping("/knowledge/archive/{archiveId}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String archiveId) {
        return ApiResponse.ok(indexService.delete(archiveId));
    }

    /** 文本转向量（调试） */
    @PostMapping("/embed")
    public ApiResponse<EmbeddingService.EmbedResult> embed(@RequestBody EmbedRequest body) {
        return ApiResponse.ok(indexService.embed(body == null ? null : body.texts));
    }

    /** 重排（调试） */
    @PostMapping("/rerank")
    public ApiResponse<Map<String, Object>> rerank(@RequestBody RerankRequest body) {
        return ApiResponse.ok(indexService.rerank(body == null ? null : body.query,
                body == null ? null : body.documents));
    }

    /** 健康检查 */
    @GetMapping("/health")
    public ApiResponse<Map<String, Object>> health() {
        return ApiResponse.ok(statusService.health());
    }

    /** 供前端下拉使用的配置：可选知识类型（含统计）与检索参数 */
    @GetMapping("/config")
    public ApiResponse<Map<String, Object>> config() {
        return ApiResponse.ok(statusService.config());
    }
}

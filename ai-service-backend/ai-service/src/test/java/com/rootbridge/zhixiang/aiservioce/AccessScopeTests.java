package com.rootbridge.zhixiang.aiservioce;

import com.rootbridge.zhixiang.aiservioce.security.ChatAccessContextResolver;
import com.rootbridge.zhixiang.aiservioce.security.DocAccessScope;
import com.rootbridge.zhixiang.aiservioce.security.GatewayHeaders;
import com.rootbridge.zhixiang.aiservioce.service.KnowledgeReferenceService;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import com.rootbridge.zhixiang.aiservioce.repository.InMemoryVectorStore;
import com.rootbridge.zhixiang.aiservioce.model.KnowledgeChunk;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 文档访问范围（DocAccessScope）与权限上下文解析、参考详情越权拦截的单测。
 * 重点回归：非连续等级集合（如角色仅勾选 L1、L4）不得被「最高等级」推断放大为 L1~L4。
 */
class AccessScopeTests {

    @Test
    void fromCodesParsesArbitrarySubsetAndInvalidInputFailsClosed() {
        DocAccessScope scope = DocAccessScope.fromCodes(List.of("l3, L4"));
        assertEquals(List.of(DataLevel.L3, DataLevel.L4), scope.levels());
        assertTrue(scope.permits(DataLevel.L3));
        assertFalse(scope.permits(DataLevel.L1));
        assertEquals(DataLevel.L3, scope.highest());

        // 非法 / 空白编码不产生任何权限（默认拒绝，而不是放开）
        assertTrue(DocAccessScope.fromCodes(List.of("L9", "", "  ")).isEmpty());
        assertTrue(DocAccessScope.fromCodes(List.of()).isEmpty());
        assertTrue(DocAccessScope.fromCodes(null).isEmpty());
    }

    @Test
    void nonContiguousScopeNeverWidensToHierarchy() {
        DocAccessScope scope = DocAccessScope.fromCodes(List.of("L1,L4"));
        assertTrue(scope.permits(DataLevel.L1));
        assertTrue(scope.permits(DataLevel.L4));
        assertFalse(scope.permits(DataLevel.L2), "仅 L1、L4 的角色不能访问 L2");
        assertFalse(scope.permits(DataLevel.L3), "仅 L1、L4 的角色不能访问 L3");
        assertEquals(DataLevel.L1, scope.highest());
        assertEquals(List.of(DataLevel.L1, DataLevel.L4), scope.levels());
    }

    @Test
    void narrowToOnlyShrinksAndRespectsRequestedCap() {
        DocAccessScope role = DocAccessScope.fromCodes(List.of("L3,L4"));
        assertEquals(List.of(DataLevel.L4), role.narrowTo(DataLevel.L4).levels(), "cap=L4 只看公开");
        assertEquals(List.of(DataLevel.L3, DataLevel.L4), role.narrowTo(DataLevel.L2).levels(),
                "cap=L2 不包含 L1，角色范围 L3/L4 保持不变");
        assertEquals(role, role.narrowTo(null), "未传 cap 不额外收窄");
        assertTrue(role.narrowTo(DataLevel.L1).permits(DataLevel.L3));

        DocAccessScope mixed = DocAccessScope.fromCodes(List.of("L1,L4"));
        assertEquals(List.of(DataLevel.L4), mixed.narrowTo(DataLevel.L2).levels(),
                "cap=L2 与 [L1,L4] 的交集只有 L4（L1 被 cap 排除）");

        // 交集为空即无权限：角色仅 L3，本次 cap=L4（只看公开资料）
        assertTrue(DocAccessScope.fromCodes(List.of("L3")).narrowTo(DataLevel.L4).isEmpty());
    }

    @Test
    void unrestrictedAndLegacyClearanceSemantics() {
        DocAccessScope all = DocAccessScope.unrestricted();
        assertTrue(all.isUnrestricted());
        assertNull(all.levels());
        assertTrue(all.permits(DataLevel.L1));
        assertEquals(DocAccessScope.ofClearance(DataLevel.L2), DocAccessScope.fromCodes(List.of("L2,L3,L4")));
        assertTrue(DocAccessScope.ofClearance(DataLevel.L4).permits(DataLevel.L4));
        assertFalse(DocAccessScope.ofClearance(DataLevel.L4).permits(DataLevel.L3));
        assertEquals(List.of(DataLevel.L4), DocAccessScope.unrestricted().narrowTo(DataLevel.L4).levels());
    }

    @Test
    void resolverComputesRoleScopeIntersectedWithRequestCap() {
        ChatAccessContextResolver resolver = new ChatAccessContextResolver();

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(GatewayHeaders.ATTR_DOC_LEVELS, "L3,L4");
        request.setAttribute(GatewayHeaders.ATTR_DOC_CLEARANCE, "L3");
        assertEquals(List.of(DataLevel.L3, DataLevel.L4), resolver.roleScope(request).levels());
        assertEquals(List.of(DataLevel.L4), resolver.resolveScope(request, DataLevel.L4).levels());

        // 非连续角色集合 + 请求 cap：结果只能是 L4
        MockHttpServletRequest mixed = new MockHttpServletRequest();
        mixed.setAttribute(GatewayHeaders.ATTR_DOC_LEVELS, "L1,L4");
        assertEquals(List.of(DataLevel.L4), resolver.resolveScope(mixed, DataLevel.L2).levels());

        // 无任何属性（旧链路直连）：按 L4 保守兜底
        assertEquals(DocAccessScope.ofClearance(DataLevel.L4), resolver.roleScope(new MockHttpServletRequest()));

        // 只有旧字段 X-Doc-Clearance：按层级展开
        MockHttpServletRequest legacy = new MockHttpServletRequest();
        legacy.setAttribute(GatewayHeaders.ATTR_DOC_CLEARANCE, "L2");
        assertEquals(List.of(DataLevel.L2, DataLevel.L3, DataLevel.L4), resolver.roleScope(legacy).levels());
    }

    @Test
    void referenceDetailEnforcesExactLevelSet() {
        InMemoryVectorStore store = new InMemoryVectorStore();
        store.upsert(List.of(
                chunk("d:0", "d", "L1", 0),
                chunk("d:1", "d", "L2", 1),
                chunk("d:2", "d", "L4", 2)));
        KnowledgeReferenceService service = new KnowledgeReferenceService(store);

        DocAccessScope mixed = DocAccessScope.fromCodes(List.of("L1,L4"));
        Map<String, Object> l1 = service.detail("d:0", mixed);
        assertEquals("L1", l1.get("level"));
        assertEquals("L4", service.detail("d:2", mixed).get("level"));
        SecurityException denied = assertThrows(SecurityException.class, () -> service.detail("d:1", mixed));
        assertTrue(denied.getMessage().contains("L2"), denied.getMessage());

        // 仅公开等级：L1、L2 均拒绝
        DocAccessScope onlyPublic = DocAccessScope.ofClearance(DataLevel.L4);
        assertThrows(SecurityException.class, () -> service.detail("d:0", onlyPublic));
        assertThrows(SecurityException.class, () -> service.detail("d:1", onlyPublic));
        assertEquals("L4", service.detail("d:2", onlyPublic).get("level"));
    }

    private static KnowledgeChunk chunk(String chunkId, String archiveId, String level, int index) {
        return new KnowledgeChunk(chunkId, archiveId, "测试文档", "tp-1", "公司资料", level, "", "txt",
                index, index * 10, index * 10 + 10, 10, "内容" + index, new float[]{1f, 0f},
                "recursive_symbol", 120, 20, "bge-m3", 2, System.currentTimeMillis());
    }
}

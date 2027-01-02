package com.rootbridge.zhixiang.aiservioce.security;

import com.rootbridge.zhixiang.aiservioce.model.DataLevel;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 对话请求的身份与文档访问范围解析：把「从请求属性/请求头还原权限上下文」的逻辑
 * 从 Controller 中收口到一处，业务代码只依赖 {@link DocAccessScope} 值对象。
 * <p>
 * 数据来源：{@code AdminRoleFilter} 按当前所选角色实时鉴权后写入的请求属性
 * {@code X-Doc-Levels}（角色勾选的等级集合）。兼容旧链路：没有 {@code X-Doc-Levels} 时
 * 按 {@code X-Doc-Clearance} 的层级语义展开；都缺失时按 L4（仅公开资料）保守兜底。
 */
@Component
public class ChatAccessContextResolver {

    /** 保守兜底：仅可访问公开资料 L4 */
    private static final DocAccessScope FALLBACK_SCOPE = DocAccessScope.ofClearance(DataLevel.L4);

    /** 当前所选角色的可访问等级范围（不含请求体本次指定的上限） */
    public DocAccessScope roleScope(HttpServletRequest request) {
        Object levelsAttr = request.getAttribute(GatewayHeaders.ATTR_DOC_LEVELS);
        if (levelsAttr != null && !String.valueOf(levelsAttr).isBlank()) {
            return DocAccessScope.fromCodes(List.of(String.valueOf(levelsAttr)));
        }
        Object legacyAttr = request.getAttribute(GatewayHeaders.ATTR_DOC_CLEARANCE);
        if (legacyAttr != null && !String.valueOf(legacyAttr).isBlank()) {
            DataLevel clearance;
            try {
                clearance = DataLevel.parseNullable(String.valueOf(legacyAttr));
            } catch (IllegalArgumentException e) {
                return FALLBACK_SCOPE;
            }
            return clearance == null ? FALLBACK_SCOPE : DocAccessScope.ofClearance(clearance);
        }
        return FALLBACK_SCOPE;
    }

    /**
     * 本次请求最终生效的访问范围：角色等级集合 ∩ 请求体 clearance 上限（只能收窄，不能扩大）。
     *
     * @param requestedCap 请求体传入的 clearance（可空；空表示不额外收窄）
     */
    public DocAccessScope resolveScope(HttpServletRequest request, DataLevel requestedCap) {
        return roleScope(request).narrowTo(requestedCap);
    }

    /** 当前所选角色的角色编码；未写入时返回 null（不做角色维度过滤） */
    public List<String> roles(HttpServletRequest request) {
        Object attr = request.getAttribute(GatewayHeaders.ATTR_USER_ROLES);
        if (attr == null) {
            return null;
        }
        String raw = String.valueOf(attr);
        if (raw.isBlank()) {
            return null;
        }
        List<String> roles = new ArrayList<>();
        for (String part : raw.split(",")) {
            String code = part.trim();
            if (!code.isEmpty()) {
                roles.add(code);
            }
        }
        return roles.isEmpty() ? null : List.copyOf(roles);
    }

    /** 网关注入的登录用户 ID；缺失时拒绝访问 */
    public String requireUserId(HttpServletRequest request) {
        String id = request.getHeader(GatewayHeaders.USER_ID);
        if (id == null || id.isBlank()) {
            throw new SecurityException("未登录或缺少用户身份");
        }
        return id.trim();
    }
}

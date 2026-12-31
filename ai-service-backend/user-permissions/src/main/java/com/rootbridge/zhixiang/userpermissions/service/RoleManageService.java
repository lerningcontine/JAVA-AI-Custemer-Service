package com.rootbridge.zhixiang.userpermissions.service;

import com.rootbridge.zhixiang.userpermissions.entity.RoleVO;
import com.rootbridge.zhixiang.userpermissions.entity.SysPermission;
import com.rootbridge.zhixiang.userpermissions.entity.SysRole;
import com.rootbridge.zhixiang.userpermissions.entity.SysRoleExample;
import com.rootbridge.zhixiang.userpermissions.mapper.SysPermissionMapper;
import com.rootbridge.zhixiang.userpermissions.mapper.SysRoleMapper;
import com.rootbridge.zhixiang.userpermissions.support.DocLevels;
import com.rootbridge.zhixiang.userpermissions.support.RoleExtRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 角色管理：角色新增 / 编辑 / 删除、菜单权限分配、文档访问密级设置，以及「默认创建账户的角色」系统设置。
 * <p>
 * 内置角色（ROLE_ADMIN / ROLE_CUSTOMER_SERVICE / ROLE_USER / ROLE_MANAGER / ROLE_HUMAN_AGENT）不可删除、不可停用、
 * 不可修改角色编码；超级管理员角色固定拥有全部启用权限，不可修改。分组节点（parent_id=0）无需绑定，菜单接口自动补齐。
 * 部分菜单为角色专属（人工客服工作台仅 ROLE_HUMAN_AGENT；内部工具仅 ROLE_ADMIN / ROLE_MANAGER；系统设置仅 ROLE_ADMIN），
 * 不能被分配给其它角色（前后端双重校验）。
 */
@Service
public class RoleManageService {

    public static final String ROLE_ADMIN_CODE = "ROLE_ADMIN";
    public static final String ROLE_HUMAN_AGENT_CODE = "ROLE_HUMAN_AGENT";

    private static final Set<String> BUILTIN_ROLE_CODES = Set.of(
            "ROLE_ADMIN", "ROLE_CUSTOMER_SERVICE", "ROLE_USER", "ROLE_MANAGER", "ROLE_HUMAN_AGENT");

    private static final Pattern ROLE_CODE_PATTERN = Pattern.compile("^ROLE_[A-Z0-9_]{2,30}$");

    private static final List<String> ADMIN_MANAGER = List.of("ROLE_ADMIN", "ROLE_MANAGER");

    /** 角色专属权限：权限码 → 允许绑定的角色编码；其余角色不可被分配这些权限 */
    private static final Map<String, List<String>> EXCLUSIVE_PERM_ROLES = Map.of(
            "group:internal_tool", ADMIN_MANAGER,
            "internal:doc-chunker:view", ADMIN_MANAGER,
            "internal:doc-chunker:use", ADMIN_MANAGER,
            "internal:rag-knowledge:view", ADMIN_MANAGER,
            "internal:rag-knowledge:manage", ADMIN_MANAGER,
            "human-service:view", List.of(ROLE_HUMAN_AGENT_CODE),
            "system-settings:view", List.of(ROLE_ADMIN_CODE)
    );

    private final SysRoleMapper roleMapper;
    private final SysPermissionMapper permissionMapper;
    private final RoleExtRepository extRepository;
    private final SystemSettingService settingService;

    public RoleManageService(SysRoleMapper roleMapper, SysPermissionMapper permissionMapper,
                             RoleExtRepository extRepository, SystemSettingService settingService) {
        this.roleMapper = roleMapper;
        this.permissionMapper = permissionMapper;
        this.extRepository = extRepository;
        this.settingService = settingService;
    }

    // ==================== 查询 ====================

    /** 全部角色（含停用），带文档访问密级、已绑定权限、是否内置、用户数 */
    public List<RoleVO> listRoles() {
        SysRoleExample example = new SysRoleExample();
        example.setOrderByClause("sort_order ASC, id ASC");
        List<SysRole> roles = roleMapper.selectByExample(example);
        Map<Long, List<String>> docMap = extRepository.allDocLevels();
        List<RoleVO> result = new ArrayList<>();
        for (SysRole role : roles) {
            result.add(buildVO(role, docMap));
        }
        return result;
    }

    /** 权限树：全部分组（parent_id=0）→ 菜单 → 按钮；节点带 exclusiveRoles 标记角色专属权限 */
    public List<Map<String, Object>> permissionTree() {
        List<SysPermission> all = permissionMapper.selectAllActive();
        Map<Long, Map<String, Object>> nodes = new LinkedHashMap<>();
        for (SysPermission p : all) {
            nodes.put(p.getId(), toNode(p));
        }
        List<Map<String, Object>> roots = new ArrayList<>();
        for (SysPermission p : all) {
            Map<String, Object> node = nodes.get(p.getId());
            Long parentId = p.getParentId();
            if (parentId == null || parentId == 0L) {
                roots.add(node);
            } else {
                Map<String, Object> parent = nodes.get(parentId);
                if (parent != null) {
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> children = (List<Map<String, Object>>) parent.get("children");
                    children.add(node);
                } else {
                    roots.add(node);
                }
            }
        }
        return roots;
    }

    /**
     * 角色的可访问文档等级集合：超级管理员固定 L1~L4 全部等级，其余取角色管理勾选的等级集合
     * （缺省 L4 仅公开）。旧数据只有 doc_level（最高密级）时已在读取层按层级展开。
     */
    public List<String> docLevelsOf(SysRole role) {
        if (role == null) {
            return List.of(DocLevels.DEFAULT);
        }
        if (ROLE_ADMIN_CODE.equals(role.getRoleCode())) {
            return DocLevels.all();
        }
        List<String> levels = extRepository.getDocLevels(role.getId());
        return levels == null || levels.isEmpty() ? List.of(DocLevels.DEFAULT) : levels;
    }

    /** 兼容字段：角色可访问等级中的最高等级（L1 最高）。超级管理员固定 L1 */
    public String docLevelOf(SysRole role) {
        if (role != null && ROLE_ADMIN_CODE.equals(role.getRoleCode())) {
            return "L1";
        }
        return DocLevels.highest(docLevelsOf(role));
    }

    /** 用户全部正常角色可访问等级的并集（旧 token 未携带所选角色时的兜底） */
    public List<String> maxDocLevelsForUser(Long userId) {
        List<SysRole> roles = roleMapper.selectActiveRolesByUserId(userId);
        if (roles == null || roles.isEmpty()) {
            return List.of(DocLevels.DEFAULT);
        }
        List<List<String>> sets = new ArrayList<>();
        for (SysRole role : roles) {
            sets.add(docLevelsOf(role));
        }
        return DocLevels.union(sets);
    }

    /** 兼容字段：用户全部正常角色中可访问到的最高等级（L1 最高），旧 token 兜底用 */
    public String maxDocLevelForUser(Long userId) {
        return DocLevels.highest(maxDocLevelsForUser(userId));
    }

    /** 当前默认创建账户的角色设置 */
    public Map<String, Object> getDefaultRoleSetting() {
        Long roleId = settingService.getDefaultRoleId();
        SysRole role = roleMapper.selectByPrimaryKey(roleId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("defaultRoleId", roleId);
        data.put("roleCode", role == null ? null : role.getRoleCode());
        data.put("roleName", role == null ? null : role.getRoleName());
        data.put("configDefaultRoleId", settingService.getConfigDefaultRoleId());
        return data;
    }

    /** 修改默认创建账户的角色：须为启用角色，且不能是超级管理员或包含角色专属权限的角色（避免注册即可越权） */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateDefaultRole(Long roleId) {
        if (roleId == null) {
            throw new IllegalArgumentException("请选择默认角色");
        }
        SysRole role = roleMapper.selectByPrimaryKey(roleId);
        if (role == null || !Byte.valueOf((byte) 0).equals(role.getStatus())) {
            throw new IllegalArgumentException("角色不存在或已停用");
        }
        if (ROLE_ADMIN_CODE.equals(role.getRoleCode())) {
            throw new IllegalArgumentException("不能将超级管理员角色设为默认创建账户的角色");
        }
        for (SysPermission p : permissionMapper.selectByRoleId(roleId)) {
            if (p.getPermCode() != null && EXCLUSIVE_PERM_ROLES.containsKey(p.getPermCode())) {
                throw new IllegalArgumentException("「" + role.getRoleName() + "」包含角色专属权限（" + p.getPermName()
                        + "），不能作为默认创建账户的角色");
            }
        }
        settingService.saveDefaultRoleId(roleId);
        return getDefaultRoleSetting();
    }

    // ==================== 写：角色 CRUD ====================

    @Transactional(rollbackFor = Exception.class)
    public RoleVO createRole(Map<String, Object> body) {
        if (body == null) {
            throw new IllegalArgumentException("请提交角色信息");
        }
        String roleCode = str(body.get("roleCode")).toUpperCase();
        if (!ROLE_CODE_PATTERN.matcher(roleCode).matches()) {
            throw new IllegalArgumentException("角色编码格式不正确：需以 ROLE_ 开头，后接 2~30 位大写字母、数字或下划线");
        }
        if (roleCodeExists(roleCode, null)) {
            throw new IllegalArgumentException("角色编码已存在：" + roleCode);
        }
        String roleName = validateRoleName(body.get("roleName"), null);
        String description = validateDescription(body.get("description"));
        Byte dataScope = parseDataScope(body.get("dataScope"), (byte) 4);
        // 可访问文档等级：前端传 docLevels 数组；旧客户端只传 docLevel（最高密级）时按层级展开
        List<String> docLevels = resolveDocLevels(body);
        if (docLevels == null) {
            docLevels = List.of(DocLevels.DEFAULT);
        }
        List<Long> permIds = normalizePermIds(body.get("permIds"), roleCode);

        int maxSort = 0;
        SysRoleExample example = new SysRoleExample();
        for (SysRole r : roleMapper.selectByExample(example)) {
            if (r.getSortOrder() != null && r.getSortOrder() > maxSort) {
                maxSort = r.getSortOrder();
            }
        }
        Date now = new Date();
        SysRole role = new SysRole();
        role.setId(cn.hutool.core.util.IdUtil.getSnowflakeNextId());
        role.setRoleCode(roleCode);
        role.setRoleName(roleName);
        role.setDescription(description);
        role.setDataScope(dataScope);
        role.setStatus((byte) 0);
        role.setSortOrder(maxSort + 1);
        role.setCreatedAt(now);
        role.setUpdatedAt(now);
        roleMapper.insertSelective(role);
        extRepository.replaceRolePermissions(role.getId(), permIds);
        extRepository.saveDocLevels(role.getId(), docLevels);
        return buildVO(role, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public RoleVO updateRole(Long roleId, Map<String, Object> body) {
        SysRole role = roleMapper.selectByPrimaryKey(roleId);
        if (role == null) {
            throw new IllegalArgumentException("角色不存在");
        }
        if (ROLE_ADMIN_CODE.equals(role.getRoleCode())) {
            throw new IllegalArgumentException("超级管理员角色固定拥有全部权限与最高文档密级，不可修改");
        }
        if (body == null) {
            body = Map.of();
        }
        boolean builtin = BUILTIN_ROLE_CODES.contains(role.getRoleCode());
        boolean roleChanged = false;
        if (body.containsKey("roleName")) {
            role.setRoleName(validateRoleName(body.get("roleName"), roleId));
            roleChanged = true;
        }
        if (body.containsKey("description")) {
            role.setDescription(validateDescription(body.get("description")));
            roleChanged = true;
        }
        if (body.containsKey("dataScope")) {
            role.setDataScope(parseDataScope(body.get("dataScope"), role.getDataScope() == null ? (byte) 4 : role.getDataScope()));
            roleChanged = true;
        }
        if (body.containsKey("status")) {
            Byte status = parseStatus(body.get("status"));
            if (builtin && status != 0) {
                throw new IllegalArgumentException("内置角色不可停用");
            }
            role.setStatus(status);
            roleChanged = true;
        }
        if (body.containsKey("docLevels") || body.containsKey("docLevel")) {
            List<String> docLevels = resolveDocLevels(body);
            if (docLevels != null) {
                extRepository.saveDocLevels(roleId, docLevels);
            }
        }
        if (body.containsKey("permIds")) {
            List<Long> permIds = normalizePermIds(body.get("permIds"), role.getRoleCode());
            extRepository.replaceRolePermissions(roleId, permIds);
        }
        if (roleChanged) {
            role.setUpdatedAt(new Date());
            roleMapper.updateByPrimaryKey(role);
        }
        return buildVO(role, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteRole(Long roleId) {
        SysRole role = roleMapper.selectByPrimaryKey(roleId);
        if (role == null) {
            throw new IllegalArgumentException("角色不存在");
        }
        if (BUILTIN_ROLE_CODES.contains(role.getRoleCode())) {
            throw new IllegalArgumentException("内置角色不可删除");
        }
        Long defaultRoleId = settingService.getDefaultRoleId();
        if (roleId.equals(defaultRoleId)) {
            throw new IllegalArgumentException("该角色是默认创建账户的角色，请先在「系统设置」中更换默认角色");
        }
        int userCount = extRepository.countUsersByRole(roleId);
        if (userCount > 0) {
            throw new IllegalArgumentException("该角色下仍有 " + userCount + " 个用户，请先调整这些用户的角色");
        }
        extRepository.deleteRolePermissions(roleId);
        extRepository.deleteDocLevel(roleId);
        roleMapper.deleteByPrimaryKey(roleId);
    }

    // ==================== 内部工具 ====================

    private RoleVO buildVO(SysRole role, Map<Long, List<String>> docMap) {
        RoleVO vo = RoleVO.of(role);
        vo.setBuiltin(BUILTIN_ROLE_CODES.contains(role.getRoleCode()));
        vo.setStatus(role.getStatus() == null ? 0 : role.getStatus().intValue());
        vo.setSortOrder(role.getSortOrder());
        vo.setUserCount(extRepository.countUsersByRole(role.getId()));
        if (ROLE_ADMIN_CODE.equals(role.getRoleCode())) {
            vo.setDocLevels(DocLevels.all());
            vo.setDocLevel("L1");
            vo.setPermIds(permissionMapper.selectAllActive().stream()
                    .filter(p -> p.getParentId() != null && p.getParentId() != 0L)
                    .map(SysPermission::getId)
                    .collect(Collectors.toList()));
        } else {
            List<String> levels = docMap != null ? docMap.get(role.getId()) : extRepository.getDocLevels(role.getId());
            if (levels == null || levels.isEmpty()) {
                levels = List.of(DocLevels.DEFAULT);
            }
            vo.setDocLevels(levels);
            vo.setDocLevel(DocLevels.highest(levels));
            vo.setPermIds(permissionMapper.selectByRoleId(role.getId()).stream()
                    .filter(p -> p.getParentId() != null && p.getParentId() != 0L)
                    .map(SysPermission::getId)
                    .collect(Collectors.toList()));
        }
        return vo;
    }

    /**
     * 解析请求中的可访问文档等级：优先 docLevels（数组/逗号字符串，显式集合，至少选 1 个）；
     * 兼容旧客户端的 docLevel（单个最高密级，按层级展开）；都未传返回 null。
     */
    private List<String> resolveDocLevels(Map<String, Object> body) {
        if (body.containsKey("docLevels")) {
            Object raw = body.get("docLevels");
            List<String> levels = DocLevels.normalizeSet(raw);
            if (levels == null || levels.isEmpty()) {
                throw new IllegalArgumentException("请至少选择一个可访问文档等级（L1 / L2 / L3 / L4）");
            }
            return levels;
        }
        if (body.containsKey("docLevel")) {
            String level = DocLevels.normalize(str(body.get("docLevel")));
            return level == null ? null : DocLevels.expand(level);
        }
        return null;
    }

    private Map<String, Object> toNode(SysPermission p) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", p.getId());
        node.put("parentId", p.getParentId());
        node.put("permCode", p.getPermCode());
        node.put("permName", p.getPermName());
        node.put("type", p.getType());
        node.put("path", p.getPath());
        node.put("sortOrder", p.getSortOrder());
        List<String> exclusive = EXCLUSIVE_PERM_ROLES.get(p.getPermCode());
        node.put("exclusiveRoles", exclusive);
        node.put("children", new ArrayList<Map<String, Object>>());
        return node;
    }

    private boolean roleCodeExists(String roleCode, Long excludeId) {
        SysRoleExample example = new SysRoleExample();
        example.createCriteria().andRoleCodeEqualTo(roleCode);
        for (SysRole r : roleMapper.selectByExample(example)) {
            if (excludeId == null || !excludeId.equals(r.getId())) {
                return true;
            }
        }
        return false;
    }

    private String validateRoleName(Object raw, Long excludeId) {
        String name = str(raw);
        if (name.isEmpty()) {
            throw new IllegalArgumentException("角色名称不能为空");
        }
        if (name.length() > 30) {
            throw new IllegalArgumentException("角色名称不能超过 30 个字符");
        }
        SysRoleExample example = new SysRoleExample();
        for (SysRole r : roleMapper.selectByExample(example)) {
            if (name.equals(r.getRoleName()) && (excludeId == null || !excludeId.equals(r.getId()))) {
                throw new IllegalArgumentException("角色名称已存在：" + name);
            }
        }
        return name;
    }

    private String validateDescription(Object raw) {
        String desc = str(raw);
        if (desc.length() > 200) {
            throw new IllegalArgumentException("角色描述不能超过 200 个字符");
        }
        return desc.isEmpty() ? null : desc;
    }

    private Byte parseDataScope(Object raw, byte fallback) {
        String s = str(raw);
        if (s.isEmpty()) {
            return fallback;
        }
        if (!"1".equals(s) && !"4".equals(s)) {
            throw new IllegalArgumentException("数据范围只能是 1（全部数据）或 4（仅本人数据）");
        }
        return Byte.valueOf(s);
    }

    private Byte parseStatus(Object raw) {
        String s = str(raw);
        if (!"0".equals(s) && !"1".equals(s)) {
            throw new IllegalArgumentException("状态值不合法（0 正常，1 停用）");
        }
        return Byte.valueOf(s);
    }

    /** 解析并校验权限 ID 列表：过滤分组节点，校验权限存在且未停用，并校验角色专属权限 */
    private List<Long> normalizePermIds(Object raw, String roleCode) {
        List<Long> ids = parseIdList(raw);
        Map<Long, SysPermission> active = new LinkedHashMap<>();
        for (SysPermission p : permissionMapper.selectAllActive()) {
            active.put(p.getId(), p);
        }
        List<Long> result = new ArrayList<>();
        for (Long pid : ids) {
            SysPermission p = active.get(pid);
            if (p == null) {
                throw new IllegalArgumentException("权限不存在或已停用：" + pid);
            }
            if (p.getParentId() == null || p.getParentId() == 0L) {
                // 分组节点仅作树形展示，无需写入 sys_role_permission
                continue;
            }
            List<String> allowed = EXCLUSIVE_PERM_ROLES.get(p.getPermCode());
            if (allowed != null && !allowed.contains(roleCode)) {
                throw new IllegalArgumentException("「" + p.getPermName() + "」为角色专属权限，仅 "
                        + String.join(" / ", allowed) + " 可用，不能分配给 " + roleCode);
            }
            if (!result.contains(pid)) {
                result.add(pid);
            }
        }
        return result;
    }

    private List<Long> parseIdList(Object raw) {
        LinkedHashSet<Long> set = new LinkedHashSet<>();
        if (raw instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    set.add(toId(item));
                }
            }
        } else if (raw instanceof String text && !text.isBlank()) {
            for (String part : text.split(",")) {
                if (!part.isBlank()) {
                    set.add(toId(part));
                }
            }
        }
        return new ArrayList<>(set);
    }

    private Long toId(Object value) {
        try {
            return Long.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("权限 ID 不合法");
        }
    }

    private String str(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}

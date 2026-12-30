package com.rootbridge.zhixiang.aiservioce.vector;

import java.util.List;
import java.util.Optional;

/** 知识类型仓储抽象：当前为进程内 + JSON 快照实现，后续可替换为数据库实现 */
public interface TypeRepository {

    List<KnowledgeType> list();

    Optional<KnowledgeType> findById(String id);

    Optional<KnowledgeType> findByName(String name);

    KnowledgeType create(String name, String description, boolean builtin);

    /** 修改名称 / 描述；name 传 null 表示不改名 */
    KnowledgeType update(String id, String name, String description);

    void delete(String id);

    /** 名称规范化校验：去首尾空白、非空、长度不超过 30 */
    static String normalizeName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("类型名称不能为空");
        }
        if (name.length() > KnowledgeType.MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("类型名称不能超过 " + KnowledgeType.MAX_NAME_LENGTH + " 字");
        }
        return name;
    }

    static String normalizeDescription(String raw) {
        String desc = raw == null ? "" : raw.trim();
        if (desc.length() > KnowledgeType.MAX_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException("类型描述不能超过 " + KnowledgeType.MAX_DESCRIPTION_LENGTH + " 字");
        }
        return desc;
    }
}

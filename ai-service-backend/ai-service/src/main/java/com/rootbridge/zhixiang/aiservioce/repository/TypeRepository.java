package com.rootbridge.zhixiang.aiservioce.repository;

import com.rootbridge.zhixiang.aiservioce.model.KnowledgeType;
import com.rootbridge.zhixiang.aiservioce.model.DataLevel;

import java.util.List;
import java.util.Optional;

/** 知识类型仓储抽象：当前为进程内 + JSON 快照实现，后续可替换为数据库实现 */
public interface TypeRepository {

    List<KnowledgeType> list();

    Optional<KnowledgeType> findById(String id);

    Optional<KnowledgeType> findByName(String name);

    /** 新建类型并指定资料等级（null 默认 L4） */
    KnowledgeType create(String name, String description, boolean builtin, DataLevel level);

    /** 新建类型，资料等级默认 L4 公开 */
    default KnowledgeType create(String name, String description, boolean builtin) {
        return create(name, description, builtin, DataLevel.DEFAULT);
    }

    /**
     * 修改名称 / 描述 / 资料等级；name 为 null 表示不改名，description 为 null 表示不改描述，
     * level 为 null 表示不改等级。
     */
    KnowledgeType update(String id, String name, String description, DataLevel level);

    /** 仅修改名称 / 描述（保留现有资料等级） */
    default KnowledgeType update(String id, String name, String description) {
        return update(id, name, description, null);
    }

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

package com.rootbridge.zhixiang.aiservioce.service;

/** 文本处理小工具：空值兜底与定长截断（参考资料 / 历史消息 / 提示词拼装共用） */
final class Texts {

    private Texts() {
    }

    static String safe(String s) {
        return s == null ? "" : s;
    }

    /** 去除首尾空白后截断到 max 个字符，超出部分以省略号结尾 */
    static String clip(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}

package com.rootbridge.zhixiang.documenttool.chunker;

/** 统一的文本空白规范化工具，供各切块器与服务层复用 */
public final class TextNormalizer {

    private TextNormalizer() {
    }

    /** 统一换行、压缩连续空行与行尾空白 */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String t = text.replace("\r\n", "\n").replace('\r', '\n');
        t = t.replaceAll("[ \t]+\n", "\n");
        t = t.replaceAll("\n{3,}", "\n\n");
        t = t.replaceAll("[ \t]{3,}", "  ");
        return t.trim();
    }
}

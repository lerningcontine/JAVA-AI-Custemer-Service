package com.rootbridge.zhixiang.aiservioce.service;

import java.util.regex.Pattern;

/**
 * 「转人工」意图识别：在 AI 问答入口拦截，命中后不再调用大模型，直接返回引导语并标记 transfer=true，
 * 前端据此自动发起人工客服接入（Netty WebSocket）。
 * <p>规则避免误伤「人工智能」等正常咨询：仅匹配「转/找/接…人工」「人工/真人 + 客服/坐席/服务…」等表达。</p>
 */
public final class HumanTransferDetector {

    private static final Pattern[] PATTERNS = {
            Pattern.compile("(转|转接|转给|接|接入|接给|找|要|叫|呼叫|换|切换|联系|安排)\\s*(到|成|个|位|一下)?\\s*(人工|真人)"),
            Pattern.compile("(人工|真人)\\s*(客服|服务|坐席|专员|接待|助理|帮助|支持|顾问)"),
            Pattern.compile("(不要|不用|别|不想).{0,6}(机器人|智能客服|AI|ai)"),
            Pattern.compile("(客服|人工)(在吗|在不在|有人吗|有活人吗)"),
            Pattern.compile("转\\s*人工")
    };

    private HumanTransferDetector() {
    }

    public static boolean isTransferIntent(String text) {
        if (text == null) {
            return false;
        }
        String t = text.trim();
        if (t.isEmpty() || t.length() > 500) {
            return false;
        }
        for (Pattern p : PATTERNS) {
            if (p.matcher(t).find()) {
                return true;
            }
        }
        return false;
    }
}

package com.rootbridge.zhixiang.humancustomerservice.ws;

import io.netty.channel.Channel;
import io.netty.util.AttributeKey;

/** Netty Channel 上保存的握手身份属性（由 AuthHandshakeHandler 写入） */
public final class WsAttrs {

    public static final AttributeKey<Long> USER_ID = AttributeKey.valueOf("human.userId");
    public static final AttributeKey<String> USERNAME = AttributeKey.valueOf("human.username");
    public static final AttributeKey<Boolean> AGENT_ROLE = AttributeKey.valueOf("human.agentRole");

    private WsAttrs() {
    }
}

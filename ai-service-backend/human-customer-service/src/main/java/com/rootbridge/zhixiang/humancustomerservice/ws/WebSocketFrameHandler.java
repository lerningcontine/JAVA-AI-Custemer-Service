package com.rootbridge.zhixiang.humancustomerservice.ws;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PongWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.util.CharsetUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** WebSocket 帧入口：把文本帧交给 HumanChatHub，处理心跳与断连 */
public class WebSocketFrameHandler extends SimpleChannelInboundHandler<WebSocketFrame> {

    private static final Logger log = LoggerFactory.getLogger(WebSocketFrameHandler.class);

    private final HumanChatHub hub;

    public WebSocketFrameHandler(HumanChatHub hub) {
        this.hub = hub;
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
        if (evt instanceof WebSocketServerProtocolHandler.HandshakeComplete) {
            hub.onOpen(ctx.channel());
        } else if (evt instanceof IdleStateEvent) {
            log.debug("WS 读空闲超时，关闭连接：{}", ctx.channel().id().asShortText());
            hub.onIdle(ctx.channel());
        } else {
            super.userEventTriggered(ctx, evt);
        }
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, WebSocketFrame frame) {
        if (frame instanceof TextWebSocketFrame text) {
            hub.onText(ctx.channel(), text.text());
        } else if (frame instanceof BinaryWebSocketFrame bin) {
            hub.onText(ctx.channel(), bin.content().toString(CharsetUtil.UTF_8));
        } else if (frame instanceof PingWebSocketFrame ping) {
            ctx.writeAndFlush(new PongWebSocketFrame(ping.content().retain()));
        } else if (frame instanceof CloseWebSocketFrame) {
            ctx.close();
        }
        // PongWebSocketFrame 等忽略
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        hub.onClose(ctx.channel());
        super.channelInactive(ctx);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.debug("WS 连接异常关闭：{}", cause.getMessage());
        hub.onClose(ctx.channel());
        ctx.close();
    }
}

package com.rootbridge.zhixiang.humancustomerservice.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.humancustomerservice.security.AuthzClient;
import com.rootbridge.zhixiang.humancustomerservice.security.TokenService;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.QueryStringDecoder;
import io.netty.util.CharsetUtil;
import io.netty.util.ReferenceCountUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * WebSocket 握手前鉴权：校验 query 参数 token（访问令牌）与 Redis 登录会话，并解析是否具备人工客服角色。
 * 校验失败直接返回 401 JSON 并关闭连接，不进入协议升级。
 */
public class AuthHandshakeHandler extends ChannelInboundHandlerAdapter {

    private static final Logger log = LoggerFactory.getLogger(AuthHandshakeHandler.class);

    private final TokenService tokenService;
    private final AuthzClient authzClient;
    private final ObjectMapper mapper;
    private final String wsPath;

    public AuthHandshakeHandler(TokenService tokenService, AuthzClient authzClient, ObjectMapper mapper, String wsPath) {
        this.tokenService = tokenService;
        this.authzClient = authzClient;
        this.mapper = mapper;
        this.wsPath = wsPath;
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        if (!(msg instanceof FullHttpRequest req)) {
            ctx.fireChannelRead(msg);
            return;
        }
        QueryStringDecoder qsd = new QueryStringDecoder(req.uri());
        if (!wsPath.equals(qsd.path())) {
            if ("/health".equals(qsd.path())) {
                writeJson(ctx, HttpResponseStatus.OK, Map.of("status", "UP", "service", "human-customer-service"));
            } else {
                writeJson(ctx, HttpResponseStatus.NOT_FOUND, Map.of("code", 404, "msg", "not found"));
            }
            ReferenceCountUtil.release(msg);
            return;
        }

        String token = firstParam(qsd, "token");
        if (token == null || token.isBlank()) {
            String auth = req.headers().get("Authorization");
            if (auth != null && auth.startsWith("Bearer ")) {
                token = auth.substring(7).trim();
            }
        }
        try {
            TokenService.AuthUser user = tokenService.verifyAccessToken(token);
            // 按 token 中选定的进入系统角色判断是否具备人工客服身份
            boolean agentRole = authzClient.isAgent(user.userId(), user.roleId());
            ctx.channel().attr(WsAttrs.USER_ID).set(user.userId());
            ctx.channel().attr(WsAttrs.USERNAME).set(user.username());
            ctx.channel().attr(WsAttrs.AGENT_ROLE).set(agentRole);
            ctx.fireChannelRead(req); // 交给 WebSocketServerProtocolHandler 完成握手，不释放
        } catch (Exception e) {
            String errMsg = e.getMessage() == null || e.getMessage().isBlank() ? "登录凭证无效或已过期" : e.getMessage();
            log.debug("WS 握手鉴权失败：{}", errMsg);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("code", 401);
            body.put("msg", errMsg);
            writeJson(ctx, HttpResponseStatus.UNAUTHORIZED, body);
            ReferenceCountUtil.release(req);
        }
    }

    private static String firstParam(QueryStringDecoder qsd, String name) {
        List<String> values = qsd.parameters().get(name);
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    private void writeJson(ChannelHandlerContext ctx, HttpResponseStatus status, Object body) {
        byte[] bytes;
        try {
            bytes = mapper.writeValueAsBytes(body);
        } catch (Exception e) {
            bytes = "{\"code\":500,\"msg\":\"error\"}".getBytes(CharsetUtil.UTF_8);
        }
        FullHttpResponse resp = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status,
                Unpooled.wrappedBuffer(bytes));
        resp.headers().set(HttpHeaderNames.CONTENT_TYPE, HttpHeaderValues.APPLICATION_JSON + "; charset=UTF-8");
        resp.headers().setInt(HttpHeaderNames.CONTENT_LENGTH, bytes.length);
        ctx.writeAndFlush(resp).addListener(ChannelFutureListener.CLOSE);
    }
}

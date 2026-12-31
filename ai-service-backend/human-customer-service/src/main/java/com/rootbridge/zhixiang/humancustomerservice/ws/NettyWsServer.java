package com.rootbridge.zhixiang.humancustomerservice.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.humancustomerservice.config.HumanProperties;
import com.rootbridge.zhixiang.humancustomerservice.security.AuthzClient;
import com.rootbridge.zhixiang.humancustomerservice.security.TokenService;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolConfig;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.concurrent.DefaultEventExecutorGroup;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 独立 Netty WebSocket 服务（默认 8031 端口，路径 /ws?token=访问令牌）。
 * 会话业务处理放在独立的 DefaultEventExecutorGroup，避免 JDBC 写入阻塞 IO 线程。
 */
@Component
public class NettyWsServer {

    private static final Logger log = LoggerFactory.getLogger(NettyWsServer.class);

    private final HumanChatHub hub;
    private final TokenService tokenService;
    private final AuthzClient authzClient;
    private final ObjectMapper mapper;
    private final HumanProperties props;

    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;
    private DefaultEventExecutorGroup businessGroup;
    private Channel serverChannel;

    public NettyWsServer(HumanChatHub hub, TokenService tokenService, AuthzClient authzClient,
                         ObjectMapper mapper, HumanProperties props) {
        this.hub = hub;
        this.tokenService = tokenService;
        this.authzClient = authzClient;
        this.mapper = mapper;
        this.props = props;
    }

    @PostConstruct
    public void start() {
        String path = props.getNetty().getPath();
        int port = props.getNetty().getPort();
        bossGroup = new NioEventLoopGroup(1);
        workerGroup = new NioEventLoopGroup();
        businessGroup = new DefaultEventExecutorGroup(8, r -> {
            Thread t = new Thread(r, "human-ws-business");
            t.setDaemon(true);
            return t;
        });
        try {
            ServerBootstrap bootstrap = new ServerBootstrap();
            bootstrap.group(bossGroup, workerGroup)
                    .channel(NioServerSocketChannel.class)
                    .option(ChannelOption.SO_BACKLOG, 128)
                    .childOption(ChannelOption.SO_KEEPALIVE, true)
                    .childOption(ChannelOption.TCP_NODELAY, true)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ChannelPipeline p = ch.pipeline();
                            p.addLast(new HttpServerCodec());
                            p.addLast(new HttpObjectAggregator(65536));
                            p.addLast(new AuthHandshakeHandler(tokenService, authzClient, mapper, path));
                            // 握手 URI 带 query（?token=...），必须开启 checkStartsWith，否则路径精确匹配失败导致无响应
                            WebSocketServerProtocolConfig wsConfig = WebSocketServerProtocolConfig.newBuilder()
                                    .websocketPath(path)
                                    .checkStartsWith(true)
                                    .allowExtensions(true)
                                    .maxFramePayloadLength(65536)
                                    .build();
                            p.addLast(new WebSocketServerProtocolHandler(wsConfig));
                            p.addLast(new IdleStateHandler(90, 0, 0));
                            p.addLast(businessGroup, new WebSocketFrameHandler(hub));
                        }
                    });
            serverChannel = bootstrap.bind(port).sync().channel();
            log.info("Netty 人工客服 WebSocket 服务已启动：ws://0.0.0.0:{}{}（每客服最多 {} 个并发会话）",
                    port, path, hub.getAgentCapacity());
        } catch (Exception e) {
            log.error("Netty WebSocket 服务启动失败（端口 {}）：{}", port, e.getMessage(), e);
        }
    }

    @PreDestroy
    public void stop() {
        // 先释放本实例的在线客服状态（转接/退回队列），再关闭连接；排队会话保留在 Redis，重启后可恢复
        try {
            hub.onServerStopping();
        } catch (Exception e) {
            log.warn("停机释放人工客服状态失败：{}", e.getMessage());
        }
        try {
            if (serverChannel != null) {
                serverChannel.close().syncUninterruptibly();
            }
        } catch (Exception ignore) {
            // ignore
        }
        if (bossGroup != null) {
            bossGroup.shutdownGracefully();
        }
        if (workerGroup != null) {
            workerGroup.shutdownGracefully();
        }
        if (businessGroup != null) {
            businessGroup.shutdownGracefully();
        }
    }

    public boolean isRunning() {
        return serverChannel != null && serverChannel.isActive();
    }
}

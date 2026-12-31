package com.rootbridge.zhixiang.humancustomerservice.config;

import com.rootbridge.zhixiang.humancustomerservice.ws.HumanChatHub;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 优雅停机钩子：在 Spring 停止 Redis 连接工厂（LettuceConnectionFactory，phase=0）之前，
 * 释放本实例的在线客服状态并把进行中会话转接/退回 Redis 队列。
 * SmartLifecycle 的高 phase 先停，因此这里取 100（晚于 Web 层停流，但早于 Redis 连接关闭）。
 */
@Component
public class HumanShutdownLifecycle implements SmartLifecycle {

    private final HumanChatHub hub;
    private volatile boolean running = false;

    public HumanShutdownLifecycle(HumanChatHub hub) {
        this.hub = hub;
    }

    @Override
    public void start() {
        running = true;
    }

    @Override
    public void stop() {
        try {
            hub.onServerStopping();
        } finally {
            running = false;
        }
    }

    @Override
    public void stop(Runnable callback) {
        try {
            stop();
        } finally {
            callback.run();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    @Override
    public int getPhase() {
        return 100;
    }
}

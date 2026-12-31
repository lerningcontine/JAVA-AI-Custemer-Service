package com.rootbridge.zhixiang.humancustomerservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/** 人工客服服务配置（human.*） */
@ConfigurationProperties(prefix = "human")
public class HumanProperties {

    private Netty netty = new Netty();
    private int agentCapacity = 10;
    private int userOfflineCloseSeconds = 60;
    /** 在线客服心跳刷新间隔（毫秒）：定期刷新 Redis 在线状态与过期时间 */
    private long onlineHeartbeatMs = 5000L;
    /** 在线客服状态有效期（毫秒）：超过该时间未收到所属实例心跳则视为离线 */
    private long onlineTtlMs = 15000L;
    /** 看门狗间隔（毫秒）：定期清理过期在线状态、回收离线客服会话、修复排队队列 */
    private long watchdogIntervalMs = 5000L;
    private String authzBaseUrl = "http://127.0.0.1:8010";
    private List<String> agentRoles = new ArrayList<>(List.of("ROLE_HUMAN_AGENT"));

    public static class Netty {
        private int port = 8031;
        private String path = "/ws";

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }
    }

    public Netty getNetty() {
        return netty;
    }

    public void setNetty(Netty netty) {
        this.netty = netty;
    }

    public int getAgentCapacity() {
        return agentCapacity;
    }

    public void setAgentCapacity(int agentCapacity) {
        this.agentCapacity = agentCapacity;
    }

    public int getUserOfflineCloseSeconds() {
        return userOfflineCloseSeconds;
    }

    public void setUserOfflineCloseSeconds(int userOfflineCloseSeconds) {
        this.userOfflineCloseSeconds = userOfflineCloseSeconds;
    }

    public long getOnlineHeartbeatMs() {
        return onlineHeartbeatMs;
    }

    public void setOnlineHeartbeatMs(long onlineHeartbeatMs) {
        this.onlineHeartbeatMs = onlineHeartbeatMs;
    }

    public long getOnlineTtlMs() {
        return onlineTtlMs;
    }

    public void setOnlineTtlMs(long onlineTtlMs) {
        this.onlineTtlMs = onlineTtlMs;
    }

    public long getWatchdogIntervalMs() {
        return watchdogIntervalMs;
    }

    public void setWatchdogIntervalMs(long watchdogIntervalMs) {
        this.watchdogIntervalMs = watchdogIntervalMs;
    }

    public String getAuthzBaseUrl() {
        return authzBaseUrl;
    }

    public void setAuthzBaseUrl(String authzBaseUrl) {
        this.authzBaseUrl = authzBaseUrl;
    }

    public List<String> getAgentRoles() {
        return agentRoles;
    }

    public void setAgentRoles(List<String> agentRoles) {
        this.agentRoles = agentRoles;
    }
}

package com.rootbridge.zhixiang.humancustomerservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/** 人工客服服务配置（human.*） */
@ConfigurationProperties(prefix = "human")
public class HumanProperties {

    private Netty netty = new Netty();
    private int agentCapacity = 3;
    private int userOfflineCloseSeconds = 60;
    private String authzBaseUrl = "http://127.0.0.1:8010";
    private List<String> agentRoles = new ArrayList<>(List.of(
            "ROLE_HUMAN_AGENT", "ROLE_ADMIN", "ROLE_CUSTOMER_SERVICE", "ROLE_MANAGER"));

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

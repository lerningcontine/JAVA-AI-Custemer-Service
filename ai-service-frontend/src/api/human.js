import request from '@/utils/request'

// 人工客服（human-customer-service）：经网关 /user-serv/human-serv/** 转发
// 前端 baseURL 为 /api，故实际路径为 /api/human-serv/**
export const humanApi = {
  // ===== 人工客服工作台 =====
  // 工作台概览：在线客服数 / 等待接入 / 我的进行中 / 今日已服务
  overview() {
    return request.get('/human-serv/api/agent/overview')
  },
  // 我的会话列表（进行中 + 最近已结束）
  sessions() {
    return request.get('/human-serv/api/agent/sessions')
  },
  // 会话消息（客服视角）
  sessionMessages(sessionId) {
    return request.get(`/human-serv/api/agent/sessions/${encodeURIComponent(sessionId)}/messages`)
  },
  // 结束会话（WebSocket 断开时的 REST 兜底）
  closeSession(sessionId) {
    return request.post(`/human-serv/api/agent/sessions/${encodeURIComponent(sessionId)}/close`)
  },
  // ===== 客户侧 =====
  // 当前进行中/排队中的人工会话（刷新页面后恢复）
  current() {
    return request.get('/human-serv/api/human/current')
  },
  userMessages(sessionId) {
    return request.get(`/human-serv/api/human/sessions/${encodeURIComponent(sessionId)}/messages`)
  }
}

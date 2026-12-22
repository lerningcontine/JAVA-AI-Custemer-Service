import request from '@/utils/request'

// AI 客服服务（ai-service）
export const aiApi = {
  // 发送消息，获取 AI 回复
  chat(data) {
    return request.post('/ai/chat', data)
  },
  // 获取会话列表
  getSessions(params) {
    return request.get('/ai/sessions', { params })
  },
  // 获取会话消息历史
  getMessages(sessionId) {
    return request.get(`/ai/sessions/${sessionId}/messages`)
  }
}

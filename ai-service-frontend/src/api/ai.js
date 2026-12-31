import request from '@/utils/request'

// AI 智能客服（ai-service）：经网关 /user-serv/ai-serv/api/chat/** 转发
// 前端 baseURL 为 /api，故实际路径为 /api/ai-serv/api/chat/**
export const aiApi = {
  // 对话模型、知识库增强与会话存储状态（模型名、是否就绪、memory 状态）
  chatInfo() {
    return request.get('/ai-serv/api/chat/info')
  },
  // 非流式问答：{ message, conversationId?, history?, useRag?, topK?, typeId?, category?, clearance? }
  chat(data) {
    return request.post('/ai-serv/api/chat', data, { timeout: 180000 })
  },
  // 参考知识详情：按 chunkId 返回完整切块内容与全部元信息
  reference(chunkId) {
    return request.get('/ai-serv/api/chat/reference', { params: { chunkId } })
  },
  // ===== 会话管理（服务端持久化，按当前登录用户隔离） =====
  // 会话列表
  sessions() {
    return request.get('/ai-serv/api/chat/sessions')
  },
  // 新建空会话，返回 { id, title, messageCount, createdAt, updatedAt }
  createSession(title) {
    return request.post('/ai-serv/api/chat/sessions', title ? { title } : {})
  },
  // 会话详情（含最近消息与参考知识元信息）
  session(conversationId) {
    return request.get(`/ai-serv/api/chat/sessions/${encodeURIComponent(conversationId)}`)
  },
  // 重命名会话
  renameSession(conversationId, title) {
    return request.put(`/ai-serv/api/chat/sessions/${encodeURIComponent(conversationId)}`, { title })
  },
  // 删除会话及其消息
  deleteSession(conversationId) {
    return request.delete(`/ai-serv/api/chat/sessions/${encodeURIComponent(conversationId)}`)
  },
  // 清空会话消息（保留会话与标题）
  clearSession(conversationId) {
    return request.delete(`/ai-serv/api/chat/sessions/${encodeURIComponent(conversationId)}/messages`)
  },
  // ===== 会话记录（跨 AI 智能客服与人工客服的统一只读视图，需 sessions:view 权限） =====
  // 分页查询：params = { keyword, type: 'AI'|'HUMAN', status: 'OPEN'|'ENDED', startDate: 'yyyy-MM-dd', endDate: 'yyyy-MM-dd', page, size }
  sessionRecords(params) {
    return request.get('/ai-serv/api/session-records', { params })
  },
  // 会话详情（含完整对话消息）：type 为 AI / HUMAN
  sessionRecordDetail(type, sessionId) {
    return request.get(`/ai-serv/api/session-records/${encodeURIComponent(type)}/${encodeURIComponent(sessionId)}`)
  }
  // 流式问答（SSE）请使用 fetch 调用 /api/ai-serv/api/chat/stream，见 views/ai-chat/index.vue
}

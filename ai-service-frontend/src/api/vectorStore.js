import request from '@/utils/request'

// 向量知识库（ai-service）
// 前端 /api/ai-serv/api/xxx -> Vite 重写为 /user-serv/ai-serv/api/xxx
// -> 网关 StripPrefix=2 -> http://localhost:8022/api/xxx（网关已完成 JWT + 会话校验）
const BASE = '/ai-serv/api'

export const vectorStoreApi = {
  // 可选业务文件类型等配置（categories 现为动态知识类型名称）
  getConfig() {
    return request.get(`${BASE}/config`)
  },
  // 切块上传向量知识库（带 typeId / 文件类型、备注等元信息）
  index(payload) {
    return request.post(`${BASE}/knowledge/index`, payload, { timeout: 180000 })
  },
  // 查看已入库切块及元信息
  list(params) {
    return request.get(`${BASE}/knowledge/list`, { params })
  },
  // 语义检索（可按 typeId / 业务文件类型过滤）
  search(payload) {
    return request.post(`${BASE}/knowledge/search`, payload)
  },
  // 按 archiveId 删除
  remove(archiveId) {
    return request.delete(`${BASE}/knowledge/archive/${encodeURIComponent(archiveId)}`)
  },
  health() {
    return request.get(`${BASE}/health`)
  },

  // ===== RAG 知识管理：知识类型 =====
  listTypes() {
    return request.get(`${BASE}/knowledge/types`)
  },
  createType(payload) {
    return request.post(`${BASE}/knowledge/types`, payload)
  },
  updateType(id, payload) {
    return request.put(`${BASE}/knowledge/types/${encodeURIComponent(id)}`, payload)
  },
  deleteType(id) {
    return request.delete(`${BASE}/knowledge/types/${encodeURIComponent(id)}`)
  },
  // ===== RAG 知识管理：类型下的文档 =====
  listArchives(typeId) {
    return request.get(`${BASE}/knowledge/archives`, { params: { typeId } })
  },
  chunksOf(archiveId) {
    return request.get(`${BASE}/knowledge/list`, { params: { archiveId } })
  },
  // ===== 检索阈值设置（全局生效，持久化） =====
  retrievalSettings() {
    return request.get(`${BASE}/knowledge/retrieval-settings`)
  },
  updateRetrievalSettings(payload) {
    return request.put(`${BASE}/knowledge/retrieval-settings`, payload)
  }
}

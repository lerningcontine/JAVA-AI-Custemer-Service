import request from '@/utils/request'

// 内部工具：document-tool 独立服务
// 前端 /api/doc-tool/api/xxx -> Vite 重写为 /user-serv/doc-tool/api/xxx
// -> 网关 StripPrefix=2 -> http://localhost:8020/api/xxx（网关已完成 JWT + 会话校验）
const BASE = '/doc-tool/api'

export const docToolApi = {
  getConfig() {
    return request.get(`${BASE}/config`)
  },
  extractFile(formData) {
    return request.post(`${BASE}/extract`, formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 180000
    })
  },
  splitText(payload) {
    return request.post(`${BASE}/extract/text`, payload, { timeout: 120000 })
  }
}

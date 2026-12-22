import axios from 'axios'
import { ElMessage } from 'element-plus'

// 创建 axios 实例
const service = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 15000
})

// 后端统一响应结构：{ code, data, msg }
// 已确认的成功码：登录=1，注册=200
const SUCCESS_CODES = [1, 200]

// 当前鉴权方案：登录成功后后端返回用户对象，前端存于 localStorage（ai-cs-user）
// 请求无需携带任何鉴权信息；后续后端接入 JWT 时，在此拦截器统一注入 Authorization 头即可
service.interceptors.request.use(
  (config) => {
    return config
  },
  (error) => Promise.reject(error)
)

// 响应拦截器
service.interceptors.response.use(
  (response) => {
    const res = response.data
    // 兼容纯文本响应（如 /hello）
    if (res === null || typeof res !== 'object' || !('code' in res)) {
      return res
    }
    if (!SUCCESS_CODES.includes(res.code)) {
      ElMessage.error(res.msg || '请求失败')
      return Promise.reject(new Error(res.msg || '请求失败'))
    }
    return res
  },
  (error) => {
    const status = error.response?.status
    if (status === 404) {
      ElMessage.error('接口不存在，请检查后端服务')
    } else if (status === 409) {
      ElMessage.error('资源冲突，可能已存在')
    } else if (status === 500) {
      ElMessage.error('服务器内部错误')
    } else if (status) {
      ElMessage.error(error.response?.data?.msg || `请求异常 (${status})`)
    } else {
      ElMessage.error('网络连接异常，请检查后端服务是否已启动')
    }
    return Promise.reject(error)
  }
)

export default service

import axios from 'axios'
import { ElMessage } from 'element-plus'
import { getToken, clearAuth } from '@/utils/auth'
import router from '@/router'

// 创建 axios 实例
const service = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 15000
})

// 后端统一响应结构：{ code, data, msg }
// 成功码为 200（登录、注册、退出均为 200）
const SUCCESS_CODES = [200]

// 请求拦截器：JWT 鉴权，网关校验后向下游注入 X-User-Id / X-Jti / X-Role-Id 等
service.interceptors.request.use(
  (config) => {
    const token = getToken()
    if (token) {
      config.headers.Authorization = `Bearer ${token}`
    }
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
    if (status === 401) {
      // 凭证无效 / 会话已被删除（退出、停用、删除、改密、踢人、切换角色后旧 token 失效）
      const skipAuth = !!error.config?.skipAuthRedirect
      clearAuth()
      window.dispatchEvent(new CustomEvent('auth:cleared'))
      if (!skipAuth && window.location.pathname !== '/login') {
        const reason = error.response?.headers?.['x-auth-reason'] || ''
        const tip = {
          SESSION_EXPIRED: '会话已失效，请重新登录'
        }[reason] || '登录已过期，请重新登录'
        ElMessage.error(tip)
        router.replace({
          path: '/login',
          query: { redirect: window.location.pathname + window.location.search }
        })
      }
    } else if (status === 403) {
      ElMessage.error(error.response?.data?.msg || '没有访问权限')
    } else if (status === 404) {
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

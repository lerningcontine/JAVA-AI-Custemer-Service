import { defineStore } from 'pinia'
import { authApi } from '@/api/auth'
import { getToken, setToken, getUser, setUser, clearAuth } from '@/utils/auth'

export const useUserStore = defineStore('user', {
  state: () => ({
    token: getToken(),
    userInfo: getUser()
  }),
  getters: {
    isLoggedIn: (state) => !!state.token,
    userName: (state) => state.userInfo?.nickname || state.userInfo?.username || '用户',
    userId: (state) => state.userInfo?.userId || state.userInfo?.id || null,
    avatar: (state) => state.userInfo?.avatar || ''
  },
  actions: {
    // 保存登录响应：{ accessToken, userId, username, nickname }
    setSession(data) {
      this.token = data.accessToken || ''
      this.userInfo = {
        id: data.userId,
        userId: data.userId,
        username: data.username,
        nickname: data.nickname
      }
      setToken(this.token)
      setUser(this.userInfo)
    },
    // 清除本地登录态（401 或退出时调用）
    clearSession() {
      this.token = ''
      this.userInfo = null
      clearAuth()
    },
    // 登录：成功码 code=200，data 为 LoginResponse
    async login(username, password) {
      const res = await authApi.login(username, password)
      if (res.code === 200 && res.data?.accessToken) {
        this.setSession(res.data)
      }
      return res
    },
    // 注册：成功码 code=200
    async register(info) {
      return await authApi.register(info)
    },
    // 退出登录：调用后端接口将 jti 加入 Redis 黑名单，再清本地凭证
    async logout() {
      try {
        await authApi.logout()
      } catch (error) {
        // 即使后端退出失败（如 token 已过期），也必须清理本地登录态
      } finally {
        this.clearSession()
      }
    }
  }
})

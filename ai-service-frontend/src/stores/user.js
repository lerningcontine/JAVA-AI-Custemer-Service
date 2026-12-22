import { defineStore } from 'pinia'
import { authApi } from '@/api/auth'

const USER_KEY = 'ai-cs-user'

export const useUserStore = defineStore('user', {
  state: () => ({
    userInfo: JSON.parse(localStorage.getItem(USER_KEY) || 'null')
  }),
  getters: {
    isLoggedIn: (state) => !!state.userInfo,
    userName: (state) => state.userInfo?.nickname || state.userInfo?.username || '用户',
    userId: (state) => state.userInfo?.id || null,
    avatar: (state) => state.userInfo?.avatar || ''
  },
  actions: {
    // 保存用户对象（后端登录成功返回完整 SysUser，无 token）
    setUser(user) {
      this.userInfo = user
      localStorage.setItem(USER_KEY, JSON.stringify(user))
    },
    // 登录：成功码 code=1
    async login(username, password) {
      const res = await authApi.login(username, password)
      if (res.code === 1 && res.data) {
        this.setUser(res.data)
      }
      return res
    },
    // 注册：成功码 code=200
    async register(info) {
      return await authApi.register(info)
    },
    // 退出登录
    logout() {
      this.userInfo = null
      localStorage.removeItem(USER_KEY)
    }
  }
})

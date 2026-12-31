import { defineStore } from 'pinia'
import { authApi } from '@/api/auth'
import { getToken, getUser, setAuth, setUser, clearAuth } from '@/utils/auth'

export const useUserStore = defineStore('user', {
  state: () => ({
    token: getToken(),
    userInfo: getUser()
  }),
  getters: {
    isLoggedIn: (state) => !!state.token,
    userName: (state) => state.userInfo?.nickname || state.userInfo?.username || '用户',
    userId: (state) => state.userInfo?.userId || state.userInfo?.id || null,
    avatar: (state) => state.userInfo?.avatar || '',
    // 当前进入系统的角色
    roleId: (state) => state.userInfo?.roleId || null,
    roleCode: (state) => state.userInfo?.roleCode || '',
    roleName: (state) => state.userInfo?.roleName || '',
    // 该账号拥有的全部正常角色
    roles: (state) => (Array.isArray(state.userInfo?.roles) ? state.userInfo.roles : []),
    hasMultipleRoles: (state) => (state.userInfo?.roles || []).length > 1
  },
  actions: {
    // 保存登录/切换角色响应：{ accessToken, userId, username, nickname, roleId, roleCode, roleName, roles }
    setSession(data) {
      this.token = data.accessToken || ''
      this.userInfo = {
        id: data.userId,
        userId: data.userId,
        username: data.username,
        nickname: data.nickname,
        roleId: data.roleId || null,
        roleCode: data.roleCode || '',
        roleName: data.roleName || '',
        roles: Array.isArray(data.roles) ? data.roles : []
      }
      setAuth(this.token, this.userInfo)
    },
    clearSession() {
      this.token = ''
      this.userInfo = null
      clearAuth()
    },
    // 合并个人资料到本地登录态（昵称变更后顶栏等处立即生效，刷新后仍保留）
    mergeProfile(profile) {
      if (!this.userInfo || !profile) return
      this.userInfo = {
        ...this.userInfo,
        nickname: profile.nickname || this.userInfo.nickname,
        realName: profile.realName || '',
        email: profile.email || '',
        phone: profile.phone || '',
        avatar: profile.avatar || ''
      }
      setUser(this.userInfo)
    },
    // 登录：成功码 code=200，data 为 LoginResponse（含 roles 角色列表与默认角色）
    async login(username, password) {
      const res = await authApi.login(username, password)
      if (res.code === 200 && res.data?.accessToken) {
        this.setSession(res.data)
      }
      return res
    },
    // 切换进入系统的角色：后端签发携带新角色的 token 并吊销旧会话
    async switchRole(roleId) {
      const res = await authApi.switchRole(roleId)
      if (res.code === 200 && res.data?.accessToken) {
        this.setSession(res.data)
      }
      return res
    },
    // 注册：成功码 code=200
    async register(info) {
      return await authApi.register(info)
    },
    // 退出登录：调用后端接口删除本次登录的 Redis 会话，再清本地凭证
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

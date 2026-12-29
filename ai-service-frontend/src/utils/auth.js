// 本地登录凭证管理（单账号登录态）
// 存储：
//   localStorage['ai-cs-token']            访问令牌（携带当前进入系统的角色 roleId / roleCode）
//   localStorage['ai-cs-user']             { id, userId, username, nickname, roleId, roleCode, roleName, roles: [{ roleId, roleCode, roleName, description }] }
//   localStorage['ai-cs-remember-username'] 记住的账号
const TOKEN_KEY = 'ai-cs-token'
const USER_KEY = 'ai-cs-user'
const REMEMBER_KEY = 'ai-cs-remember-username'

export function getToken() {
  try {
    return localStorage.getItem(TOKEN_KEY) || ''
  } catch {
    return ''
  }
}

export function setToken(token) {
  try {
    if (token) {
      localStorage.setItem(TOKEN_KEY, token)
    } else {
      localStorage.removeItem(TOKEN_KEY)
    }
  } catch {
    // ignore quota errors
  }
}

export function getUser() {
  try {
    const raw = localStorage.getItem(USER_KEY)
    const user = raw ? JSON.parse(raw) : null
    return user && typeof user === 'object' ? user : null
  } catch {
    return null
  }
}

export function setUser(user) {
  try {
    if (user) {
      localStorage.setItem(USER_KEY, JSON.stringify(user))
    } else {
      localStorage.removeItem(USER_KEY)
    }
  } catch {
    // ignore quota errors
  }
}

/** 一次性写入凭证与用户信息（登录 / 切换角色成功时使用） */
export function setAuth(token, user) {
  setToken(token || '')
  setUser(user || null)
}

export function clearAuth() {
  setToken('')
  setUser(null)
}

export function getRememberedUsername() {
  try {
    return localStorage.getItem(REMEMBER_KEY) || ''
  } catch {
    return ''
  }
}

export function setRememberedUsername(username) {
  try {
    if (username) {
      localStorage.setItem(REMEMBER_KEY, username)
    } else {
      localStorage.removeItem(REMEMBER_KEY)
    }
  } catch {
    // ignore
  }
}

/** 清理旧版多身份槽位遗留的本地存储（已改为账号多角色 + 登录选角色，不再使用槽位） */
export function cleanupLegacySlots() {
  try {
    const legacyKeys = []
    for (let i = 0; i < localStorage.length; i++) {
      const key = localStorage.key(i)
      if (key && (key === 'ai-cs-profiles' || key.startsWith('ai-cs-auth:') || key.startsWith('ai-cs-remember-username:'))) {
        legacyKeys.push(key)
      }
    }
    legacyKeys.forEach((key) => localStorage.removeItem(key))
    sessionStorage.removeItem('ai-cs-slot')
  } catch {
    // ignore
  }
}

/** 解析 JWT 载荷（失败返回 null） */
export function decodeToken(token) {
  if (!token) return null
  try {
    const parts = token.split('.')
    if (parts.length !== 3) return null
    let payload = parts[1].replace(/-/g, '+').replace(/_/g, '/')
    while (payload.length % 4) payload += '='
    return JSON.parse(atob(payload))
  } catch {
    return null
  }
}

// 同步解析 JWT 的 exp，用于路由守卫提前拦截过期 token，避免「先渲染页面再 401 跳转」
export function isTokenValid(token = getToken(), leewaySeconds = 10) {
  if (!token) return false
  try {
    const payload = decodeToken(token)
    const exp = payload?.exp
    return typeof exp === 'number' && exp * 1000 > Date.now() + leewaySeconds * 1000
  } catch {
    return false
  }
}

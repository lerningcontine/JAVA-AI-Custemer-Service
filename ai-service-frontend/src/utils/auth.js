// 本地登录凭证管理（token + 用户信息）
const TOKEN_KEY = 'ai-cs-token'
const USER_KEY = 'ai-cs-user'

export function getToken() {
  return localStorage.getItem(TOKEN_KEY) || ''
}

export function setToken(token) {
  if (token) {
    localStorage.setItem(TOKEN_KEY, token)
  } else {
    localStorage.removeItem(TOKEN_KEY)
  }
}

export function getUser() {
  try {
    return JSON.parse(localStorage.getItem(USER_KEY) || 'null')
  } catch {
    return null
  }
}

export function setUser(user) {
  if (user) {
    localStorage.setItem(USER_KEY, JSON.stringify(user))
  } else {
    localStorage.removeItem(USER_KEY)
  }
}

export function clearAuth() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}

// 同步解析 JWT 的 exp，用于路由守卫提前拦截过期 token，避免「先渲染页面再 401 跳转」
export function isTokenValid(token = getToken(), leewaySeconds = 10) {
  if (!token) return false
  try {
    const parts = token.split('.')
    if (parts.length !== 3) return false
    let payload = parts[1].replace(/-/g, '+').replace(/_/g, '/')
    while (payload.length % 4) payload += '='
    const { exp } = JSON.parse(atob(payload))
    return typeof exp === 'number' && exp * 1000 > Date.now() + leewaySeconds * 1000
  } catch {
    return false
  }
}

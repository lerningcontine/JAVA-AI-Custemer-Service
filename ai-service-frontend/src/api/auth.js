import request from '@/utils/request'

// 用户权限服务（user-permissions），经网关 /user-serv 转发
export const authApi = {
  // 登录：后端用 @RequestParam 接收表单参数，返回 LoginResponse（含 accessToken）
  login(username, password) {
    const params = new URLSearchParams()
    params.append('username', username)
    params.append('password', password)
    return request.post('/user_into/login', params, {
      headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' }
    })
  },
  // 注册：后端用 @RequestBody 接收 SysUser JSON
  register(data) {
    return request.post('/user_into/register', data)
  },
  // 退出：前端只需携带 Authorization，网关解析 JWT 后注入 X-Jti / X-Exp 给下游
  logout() {
    return request.post('/user_into/logout')
  },
  // 连通性测试（检测用途，不触发 401 自动跳转）
  hello() {
    return request.get('/hello', { skipAuthRedirect: true })
  }
}

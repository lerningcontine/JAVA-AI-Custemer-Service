import request from '@/utils/request'
import { encryptPassword } from '@/utils/rsa'

// 用户权限服务（user-permissions），经网关 /user-serv 转发
export const authApi = {
  // 登录：密码经 RSA 公钥加密后以表单提交；encrypted=true 表示 password 为 Base64 密文
  async login(username, password) {
    const { value, encrypted } = await encryptPassword(password)
    const params = new URLSearchParams()
    params.append('username', username)
    params.append('password', value)
    params.append('encrypted', String(encrypted))
    return request.post('/user_into/login', params, {
      headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' }
    })
  },
  // 注册：后端用 @RequestBody 接收 SysUser JSON；passwordHash 经 RSA 加密，encrypted 走 query 参数
  async register(data) {
    const { value, encrypted } = await encryptPassword(data.passwordHash)
    return request.post(
      '/user_into/register',
      { ...data, passwordHash: value },
      { params: { encrypted: encrypted ? 'true' : 'false' } }
    )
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

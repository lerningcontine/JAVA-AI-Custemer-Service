import request from '@/utils/request'
import { encryptPassword } from '@/utils/rsa'

// 用户权限服务（user-permissions），经网关 /user-serv 转发
export const authApi = {
  // 登录：密码经 RSA 公钥加密后以表单提交；encrypted=true 表示 password 为 Base64 密文
  // 响应 data 含 accessToken、默认角色 roleId/roleCode/roleName 与角色列表 roles（多角色时前端弹出选择）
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
  // 切换进入系统的角色：以当前 token 调用，roleId 须已分配给该账号；返回新的 accessToken 与角色信息（旧 token 立即失效）
  switchRole(roleId) {
    return request.post('/user_into/switch-role', null, { params: { roleId } })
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
  // 当前登录用户资料（个人中心）：所有角色均可查看本人资料
  getMe() {
    return request.get('/user_into/me')
  },
  // 修改本人资料：{ nickname, realName, email, phone }，返回保存后的完整资料
  updateProfile(data) {
    return request.put('/user_into/profile', data)
  },
  // 修改密码：密码经 RSA 加密（失败降级明文）；成功后后端作废全部会话，需重新登录
  async changePassword(oldPassword, newPassword) {
    const oldEnc = await encryptPassword(oldPassword)
    const newEnc = await encryptPassword(newPassword)
    const bothEncrypted = oldEnc.encrypted && newEnc.encrypted
    const params = new URLSearchParams()
    params.append('oldPassword', bothEncrypted ? oldEnc.value : oldPassword)
    params.append('newPassword', bothEncrypted ? newEnc.value : newPassword)
    params.append('encrypted', String(bothEncrypted))
    return request.post('/user_into/change-password', params, {
      headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' }
    })
  },
  // 连通性测试（检测用途，不触发 401 自动跳转）
  hello() {
    return request.get('/hello', { skipAuthRedirect: true })
  }
}

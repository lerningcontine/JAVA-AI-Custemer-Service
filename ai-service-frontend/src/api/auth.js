import request from '@/utils/request'

// 用户权限服务（user-permissions），经网关 /user-serv 转发
export const authApi = {
  // 登录：后端用 @RequestParam 接收表单参数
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
  // 连通性测试
  hello() {
    return request.get('/hello')
  }
}

import request from '@/utils/request'

// 用户数据管理（user-permissions），经网关 /user-serv 转发
export const userManageApi = {
  list() {
    return request.get('/system_front/users')
  },
  // 全部正常角色（超级管理员分配角色时选择）
  roles() {
    return request.get('/system_front/roles')
  },
  create(data) {
    return request.post('/system_front/users', data)
  },
  // 雪花 ID 为 19 位，必须按字符串传递，避免 JS Number 精度丢失
  update(id, data) {
    return request.put(`/system_front/users/${String(id)}`, data)
  },
  // 给用户分配多个角色（覆盖式替换）；角色变化后该用户需重新登录选择角色
  assignRoles(id, roleIds) {
    return request.put(`/system_front/users/${String(id)}/roles`, { roleIds })
  },
  remove(id) {
    return request.delete(`/system_front/users/${String(id)}`)
  }
}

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
  },
  // ===== 角色管理 =====
  // 权限树（分组 → 菜单 → 按钮，节点带 exclusiveRoles 标记角色专属权限）
  permissionTree() {
    return request.get('/system_front/permissions')
  },
  createRole(data) {
    return request.post('/system_front/roles', data)
  },
  updateRole(id, data) {
    return request.put(`/system_front/roles/${String(id)}`, data)
  },
  removeRole(id) {
    return request.delete(`/system_front/roles/${String(id)}`)
  },
  // ===== 系统设置：默认创建账户的角色 =====
  getDefaultRole() {
    return request.get('/system_front/settings/default-role')
  },
  updateDefaultRole(roleId) {
    return request.put('/system_front/settings/default-role', { roleId })
  }
}

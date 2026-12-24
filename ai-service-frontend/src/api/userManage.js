import request from '@/utils/request'

// 用户数据管理（user-permissions），经网关 /user-serv 转发
export const userManageApi = {
  list() {
    return request.get('/system_front/users')
  },
  create(data) {
    return request.post('/system_front/users', data)
  },
  // 雪花 ID 为 19 位，必须按字符串传递，避免 JS Number 精度丢失
  update(id, data) {
    return request.put(`/system_front/users/${String(id)}`, data)
  },
  remove(id) {
    return request.delete(`/system_front/users/${String(id)}`)
  }
}

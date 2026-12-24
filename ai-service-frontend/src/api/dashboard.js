import request from '@/utils/request'

// 工作台数据（user-permissions），经网关 /user-serv 转发
// 前端 /api/system_front/dashboard → 网关 /user-serv/system_front/dashboard → 8010 /system_front/dashboard
export const dashboardApi = {
  getDashboard() {
    return request.get('/system_front/dashboard')
  }
}

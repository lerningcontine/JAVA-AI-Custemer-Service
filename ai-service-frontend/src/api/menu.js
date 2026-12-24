import request from '@/utils/request'

// 动态菜单（user-permissions），经网关 /user-serv 转发
// 前端 /api/system_front/menus → 网关 /user-serv/system_front/menus → 8010 /system_front/menus
export const menuApi = {
  getMenus() {
    return request.get('/system_front/menus')
  }
}

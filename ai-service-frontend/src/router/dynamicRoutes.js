// 组件白名单：绝不直接动态 import 数据库返回的 component 字符串
export const COMPONENT_MAP = {
  'dashboard/index': () => import('@/views/dashboard/index.vue'),
  'ai-chat/index': () => import('@/views/ai-chat/index.vue'),
  'human-service/index': () => import('@/views/human-service/index.vue'),
  'sessions/index': () => import('@/views/sessions/index.vue'),
  'user-manage/index': () => import('@/views/user-manage/index.vue'),
  'profile/index': () => import('@/views/profile/index.vue')
}

/** 把后端菜单树转换成挂在 Layout 下的 vue-router 子路由 */
export function buildDynamicRoutes(menus) {
  const routes = []
  for (const group of menus || []) {
    for (const item of group.children || []) {
      const component = COMPONENT_MAP[item.component]
      if (!component || !item.path) continue
      routes.push({
        path: item.path.replace(/^\/+/, ''),
        name: 'Dynamic_' + item.permCode,
        component,
        meta: {
          title: item.title,
          icon: item.icon,
          permCode: item.permCode,
          group: group.title,
          dynamic: true
        }
      })
    }
  }
  return routes
}

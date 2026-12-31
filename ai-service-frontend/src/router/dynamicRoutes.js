// 组件白名单：绝不直接动态 import 数据库返回的 component 字符串
export const COMPONENT_MAP = {
  'dashboard/index': () => import('@/views/dashboard/index.vue'),
  'ai-chat/index': () => import('@/views/ai-chat/index.vue'),
  'human-service/index': () => import('@/views/human-service/index.vue'),
  'sessions/index': () => import('@/views/sessions/index.vue'),
  'user-manage/index': () => import('@/views/user-manage/index.vue'),
  'role-manage/index': () => import('@/views/role-manage/index.vue'),
  'profile/index': () => import('@/views/profile/index.vue'),
  'system-settings/index': () => import('@/views/system-settings/index.vue'),
  'internal-tools/doc-chunker/index': () => import('@/views/internal-tools/doc-chunker/index.vue'),
  'internal-tools/rag-knowledge/index': () => import('@/views/internal-tools/rag-knowledge/index.vue')
}

/** 系统内所有已知业务页面的路径（用于区分「页面不存在」与「当前角色无权限」） */
export const KNOWN_PAGE_PATHS = Object.keys(COMPONENT_MAP).map((key) => '/' + key.replace(/\/index$/, ''))

/** 已由静态路由直接注册的内置页面：即使角色菜单里有对应项也不重复注册动态路由（菜单仍正常展示） */
const BUILTIN_PAGE_COMPONENTS = new Set(['profile/index'])

/** 把后端菜单树转换成挂在 Layout 下的 vue-router 子路由 */
export function buildDynamicRoutes(menus) {
  const routes = []
  for (const group of menus || []) {
    for (const item of group.children || []) {
      if (BUILTIN_PAGE_COMPONENTS.has(item.component)) continue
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
          // 内部工具等敏感页面：在菜单可见性之外再做一层角色白名单
          roles: group.permCode === 'group:internal_tool' ? ['ROLE_ADMIN', 'ROLE_MANAGER'] : undefined,
          dynamic: true
        }
      })
    }
  }
  return routes
}

import { createRouter, createWebHistory } from 'vue-router'
import { clearAuth, isTokenValid } from '@/utils/auth'
import { buildDynamicRoutes, KNOWN_PAGE_PATHS } from '@/router/dynamicRoutes'

// 静态路由（无需登录即可访问）
export const constantRoutes = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/login/index.vue'),
    meta: { title: '登录', public: true }
  },
  {
    path: '/register',
    name: 'Register',
    component: () => import('@/views/register/index.vue'),
    meta: { title: '注册', public: true }
  },
  {
    path: '/404',
    name: 'NotFound',
    component: () => import('@/views/error/404.vue'),
    meta: { title: '页面不存在', public: true }
  },
  {
    path: '/403',
    name: 'Forbidden',
    component: () => import('@/views/error/403.vue'),
    meta: { title: '无权访问', public: true }
  }
]

// 基础布局路由：业务子路由由后端菜单接口动态注册
export const asyncRoutes = [
  {
    path: '/',
    name: 'Layout',
    component: () => import('@/layout/index.vue'),
    redirect: '/dashboard',
    children: [
      {
        // 个人中心：所有已登录角色都可查看 / 修改本人资料，不依赖 RBAC 菜单授权
        // （顶栏头像下拉「个人中心」入口对所有角色展示，不能因角色无 profile:view 菜单而 403）
        path: 'profile',
        name: 'Profile',
        component: () => import('@/views/profile/index.vue'),
        meta: { title: '个人中心', group: '系统管理', icon: 'Setting' }
      }
    ]
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes: [
    ...constantRoutes,
    ...asyncRoutes,
    // 通配兜底不能直接 redirect：否则首次访问动态路由时，会在守卫加载菜单之前被改写到 /404
    {
      path: '/:pathMatch(.*)*',
      name: 'CatchAll',
      component: () => import('@/views/error/404.vue'),
      meta: { title: '页面不存在' }
    }
  ],
  scrollBehavior: () => ({ top: 0 })
})

/** 注册动态路由；重复调用时先清理旧的动态路由 */
export function registerDynamicRoutes(menus) {
  removeDynamicRoutes()
  for (const route of buildDynamicRoutes(menus)) {
    router.addRoute('Layout', route)
  }
}

/** 取菜单树中第一个可访问的页面路径（用于无 dashboard 权限的角色落默认页） */
function firstMenuPath(menus) {
  for (const group of menus || []) {
    for (const item of group.children || []) {
      if (item.path) return item.path
    }
  }
  return ''
}

/** 移除所有由菜单接口注册的动态路由（退出/切换角色时调用） */
export function removeDynamicRoutes() {
  for (const route of router.getRoutes()) {
    if (route.meta?.dynamic && route.name) {
      router.removeRoute(route.name)
    }
  }
}

// 前置守卫：渲染前拦截未登录 / 过期 token，并按当前进入角色的 RBAC 菜单动态注册路由
router.beforeEach(async (to) => {
  if (to.meta.public) {
    // 已登录时访问登录/注册页直接进入系统（退出登录时凭证已清除，不会命中这里）
    if ((to.name === 'Login' || to.name === 'Register') && isTokenValid()) {
      return { path: '/dashboard', replace: true }
    }
    return true
  }
  if (!isTokenValid()) {
    clearAuth()
    window.dispatchEvent(new CustomEvent('auth:cleared'))
    return {
      path: '/login',
      query: to.fullPath && to.fullPath !== '/' ? { redirect: to.fullPath } : {}
    }
  }

  // 动态 import 避免 router ↔ request 的模块循环依赖
  const { useMenuStore } = await import('@/stores/menu')
  const menuStore = useMenuStore()
  if (!menuStore.loaded) {
    try {
      // 菜单与权限按当前 token 中选定的角色计算（一个账号多角色，登录时选定其一进入系统）
      await menuStore.loadMenus()
      registerDynamicRoutes(menuStore.menus)
    } catch (e) {
      // 菜单接口失败时置 loaded 避免导航死循环；
      // 但若已因 401 清掉凭证，则保持未加载，待下次登录重新拉取
      if (isTokenValid()) {
        menuStore.loaded = true
      }
    }
    return { path: to.path, query: to.query, hash: to.hash, replace: true }
  }
  // 无 /dashboard（工作台）权限的角色（例如只有「AI 智能客服 + 人工客服工作台」的人工客服）访问默认首页时跳到首个有权限菜单
  const hasDashboard = (menuStore.permissions || []).includes('dashboard:view')
  if ((to.path === '/' || to.path === '/dashboard') && !hasDashboard) {
    const first = firstMenuPath(menuStore.menus)
    if (first && first !== to.path) {
      return { path: first }
    }
  }
  // 角色白名单二次校验：即使动态路由已被注册，非白名单角色也不能直接输入 URL 访问
  const requiredRoles = to.meta?.roles
  if (requiredRoles && requiredRoles.length) {
    const allowed = (menuStore.roles || []).some((r) => requiredRoles.includes(r))
    if (!allowed) return { path: '/403', query: { from: to.fullPath }, replace: true }
  }
  // 动态路由按当前角色的菜单注册：未匹配到路由时，若路径属于系统已知页面，说明是「当前角色未被授权」而非页面不存在
  if (to.name === 'CatchAll' && (menuStore.menus || []).length) {
    const cleanPath = to.path.replace(/\/+$/, '') || '/'
    if (KNOWN_PAGE_PATHS.includes(cleanPath)) {
      return { path: '/403', query: { from: to.fullPath }, replace: true }
    }
  }
  return true
})

export default router

import { createRouter, createWebHistory } from 'vue-router'
import { clearAuth, isTokenValid } from '@/utils/auth'
import { buildDynamicRoutes } from '@/router/dynamicRoutes'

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
  }
]

// 基础布局路由：业务子路由由后端菜单接口动态注册
export const asyncRoutes = [
  {
    path: '/',
    name: 'Layout',
    component: () => import('@/layout/index.vue'),
    redirect: '/dashboard',
    children: []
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

/** 移除所有由菜单接口注册的动态路由（退出/切换账号时调用） */
export function removeDynamicRoutes() {
  for (const route of router.getRoutes()) {
    if (route.meta?.dynamic && route.name) {
      router.removeRoute(route.name)
    }
  }
}

// 前置守卫：渲染前拦截未登录 / 过期 token，并按 RBAC 菜单动态注册路由
router.beforeEach(async (to) => {
  if (to.meta.public) return true
  if (!isTokenValid()) {
    clearAuth()
    window.dispatchEvent(new CustomEvent('auth:cleared'))
    return { path: '/login', query: { redirect: to.fullPath } }
  }

  // 动态 import 避免 router ↔ request 的模块循环依赖
  const { useMenuStore } = await import('@/stores/menu')
  const menuStore = useMenuStore()
  if (!menuStore.loaded) {
    try {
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
  return true
})

export default router

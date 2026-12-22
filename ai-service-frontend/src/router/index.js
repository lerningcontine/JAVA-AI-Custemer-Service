import { createRouter, createWebHistory } from 'vue-router'
import { useUserStore } from '@/stores/user'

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

// 动态路由（需要登录，挂在基础布局下）
// meta.group 用于侧边栏菜单分组
export const asyncRoutes = [
  {
    path: '/',
    component: () => import('@/layout/index.vue'),
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'Dashboard',
        component: () => import('@/views/dashboard/index.vue'),
        meta: { title: '工作台', icon: 'House', group: '概览' }
      },
      {
        path: 'ai-chat',
        name: 'AiChat',
        component: () => import('@/views/ai-chat/index.vue'),
        meta: { title: 'AI 智能客服', icon: 'ChatDotRound', group: '客服中心' }
      },
      {
        path: 'human-service',
        name: 'HumanService',
        component: () => import('@/views/human-service/index.vue'),
        meta: { title: '人工客服', icon: 'Service', group: '客服中心' }
      },
      {
        path: 'sessions',
        name: 'Sessions',
        component: () => import('@/views/sessions/index.vue'),
        meta: { title: '会话记录', icon: 'Tickets', group: '客服中心' }
      },
      {
        path: 'user-manage',
        name: 'UserManage',
        component: () => import('@/views/user-manage/index.vue'),
        meta: { title: '用户管理', icon: 'User', group: '系统管理' }
      },
      {
        path: 'profile',
        name: 'Profile',
        component: () => import('@/views/profile/index.vue'),
        meta: { title: '个人中心', icon: 'Setting', group: '系统管理' }
      }
    ]
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes: [...constantRoutes, ...asyncRoutes, { path: '/:pathMatch(.*)*', redirect: '/404' }],
  scrollBehavior: () => ({ top: 0 })
})

// 路由守卫：未登录跳转登录页
router.beforeEach((to, from, next) => {
  const userStore = useUserStore()
  if (to.meta?.public || userStore.isLoggedIn) {
    next()
  } else {
    next({ path: '/login', query: { redirect: to.fullPath } })
  }
})

export default router

import { createApp } from 'vue'
import { createPinia } from 'pinia'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'

import App from './App.vue'
import router, { removeDynamicRoutes } from './router'
import { useUserStore } from '@/stores/user'
import { useMenuStore } from '@/stores/menu'
import { permissionDirective } from '@/directives/permission'
import { cleanupLegacySlots } from '@/utils/auth'
import '@/assets/styles/index.css'

// 清理旧版多身份槽位遗留的本地存储（升级后不再使用槽位机制）
cleanupLegacySlots()

const app = createApp(App)
const pinia = createPinia()

// 注册 Pinia
app.use(pinia)

// 守卫或响应拦截器清除凭证时，同步清空 Pinia 内存态与动态路由
window.addEventListener('auth:cleared', () => {
  useUserStore(pinia).clearSession()
  useMenuStore(pinia).clearMenus()
  removeDynamicRoutes()
})

// 按钮级权限指令
app.directive('permission', permissionDirective)

// 注册路由
app.use(router)

// 注册全部 Element Plus 图标（供 <component :is> 动态渲染使用）
for (const [key, component] of Object.entries(ElementPlusIconsVue)) {
  app.component(key, component)
}

app.mount('#app')

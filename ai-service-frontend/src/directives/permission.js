import { useMenuStore } from '@/stores/menu'

/** 按钮级权限：v-permission="'user:add'" 或 v-permission="['user:edit', 'user:delete']" */
export const permissionDirective = {
  mounted(el, binding) {
    const menuStore = useMenuStore()
    const required = binding.value
    const allowed = Array.isArray(required)
      ? required.some((code) => menuStore.hasPermission(code))
      : menuStore.hasPermission(required)
    if (!allowed) {
      el.style.display = 'none'
    }
  }
}

import { defineStore } from 'pinia'
import { menuApi } from '@/api/menu'

export const useMenuStore = defineStore('menu', {
  state: () => ({
    menus: [],
    permissions: [],
    roles: [],
    loaded: false
  }),
  actions: {
    async loadMenus() {
      const res = await menuApi.getMenus()
      const data = res?.data || {}
      this.menus = Array.isArray(data.menus) ? data.menus : []
      this.permissions = Array.isArray(data.permissions) ? data.permissions : []
      this.roles = Array.isArray(data.roles) ? data.roles : []
      this.loaded = true
    },
    clearMenus() {
      this.menus = []
      this.permissions = []
      this.roles = []
      this.loaded = false
    },
    hasPermission(code) {
      return this.permissions.includes(code)
    },
    hasRole(code) {
      return this.roles.includes(code)
    }
  }
})

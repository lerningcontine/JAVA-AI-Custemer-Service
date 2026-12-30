<template>
  <div class="app-layout">
    <!-- 侧边栏 -->
    <aside class="sidebar" :class="{ collapsed: isCollapsed }">
      <div class="logo" @click="router.push('/dashboard')">
        <el-icon class="logo-icon"><ChatDotRound /></el-icon>
        <span v-show="!isCollapsed" class="logo-text">AI 客服平台</span>
      </div>
      <el-menu
        :default-active="route.path"
        :collapse="isCollapsed"
        :collapse-transition="false"
        background-color="#001529"
        text-color="#bfcbd9"
        active-text-color="#409eff"
        router
        class="side-menu"
      >
        <template v-for="group in menuGroups" :key="group.name">
          <div v-show="!isCollapsed" class="menu-group-title">{{ group.name }}</div>
          <el-menu-item
            v-for="item in group.items"
            :key="item.path"
            :index="item.path"
          >
            <el-icon v-if="item.meta?.icon"><component :is="item.meta.icon" /></el-icon>
            <template #title>{{ item.meta?.title }}</template>
          </el-menu-item>
        </template>
      </el-menu>
    </aside>

    <!-- 右侧主体 -->
    <div class="main-wrapper">
      <!-- 顶栏 -->
      <header class="header">
        <div class="header-left">
          <el-icon class="collapse-btn" @click="isCollapsed = !isCollapsed">
            <component :is="isCollapsed ? 'Expand' : 'Fold'" />
          </el-icon>
          <el-breadcrumb separator="/">
            <el-breadcrumb-item>{{ route.meta?.group || '首页' }}</el-breadcrumb-item>
            <el-breadcrumb-item>{{ route.meta?.title || '' }}</el-breadcrumb-item>
          </el-breadcrumb>
        </div>
        <div class="header-right">
          <el-tooltip content="后端服务状态" placement="bottom">
            <span class="status-indicator" :class="{ online: backendOnline }">
              <span class="status-dot"></span>{{ backendOnline ? '服务正常' : '服务离线' }}
            </span>
          </el-tooltip>
          <el-dropdown @command="handleCommand">
            <span class="user-info">
              <el-avatar :size="30" class="user-avatar">{{ userStore.userName.charAt(0) }}</el-avatar>
              <span class="user-name">{{ userStore.userName }}</span>
              <el-tag v-if="userStore.roleName" size="small" effect="light" class="role-badge">{{ userStore.roleName }}</el-tag>
              <el-icon><ArrowDown /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="profile">
                  <el-icon><User /></el-icon>个人中心
                </el-dropdown-item>
                <el-dropdown-item v-if="userStore.hasMultipleRoles" command="switch">
                  <el-icon><Refresh /></el-icon>切换角色
                </el-dropdown-item>
                <el-dropdown-item command="logout" divided>
                  <el-icon><SwitchButton /></el-icon>退出登录
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <!-- 内容区 -->
      <main class="content">
        <router-view v-slot="{ Component }">
          <transition name="fade" mode="out-in">
            <component :is="Component" />
          </transition>
        </router-view>
      </main>
    </div>

    <!-- 切换角色：同一账号拥有多个角色时可切换进入系统使用的角色 -->
    <el-dialog v-model="roleDialog.visible" title="切换角色" width="480px" append-to-body>
      <div class="role-dialog-tip">
        当前账号「{{ userStore.userName }}」拥有多个角色，切换后将以新角色重新进入系统（菜单、权限与实时连接会按新角色生效）。
      </div>
      <div class="role-list">
        <div
          v-for="r in userStore.roles"
          :key="r.roleId"
          class="role-row"
          :class="{ current: r.roleId === userStore.roleId }"
        >
          <div class="role-row-main">
            <span class="role-row-name">{{ r.roleName }}</span>
            <span class="role-row-desc">{{ r.description || r.roleCode }}</span>
            <el-tag v-if="r.roleId === userStore.roleId" size="small" type="success" effect="light">当前</el-tag>
          </div>
          <el-button
            size="small"
            type="primary"
            :plain="r.roleId !== userStore.roleId"
            :disabled="r.roleId === userStore.roleId"
            :loading="roleDialog.loadingRoleId === r.roleId"
            @click="switchRole(r)"
          >
            {{ r.roleId === userStore.roleId ? '使用中' : '切换' }}
          </el-button>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { useMenuStore } from '@/stores/menu'
import { authApi } from '@/api/auth'
import { removeDynamicRoutes } from '@/router'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const menuStore = useMenuStore()
const isCollapsed = ref(false)
const backendOnline = ref(false)

// 切换角色对话框
const roleDialog = reactive({ visible: false, loadingRoleId: null })

// 侧边栏完全由后端 RBAC 菜单树驱动（按当前进入系统的角色计算）
const menuGroups = computed(() =>
  (menuStore.menus || [])
    .map((group) => ({
      name: group.title,
      items: (group.children || []).map((item) => ({
        path: item.path,
        meta: { title: item.title, icon: item.icon }
      }))
    }))
    .filter((group) => group.items.length > 0)
)

onMounted(async () => {
  try {
    await authApi.hello()
    backendOnline.value = true
  } catch (e) {
    backendOnline.value = false
  }
})

async function handleCommand(command) {
  if (command === 'logout') {
    await userStore.logout()
    // 退出后清空上一身份/角色的菜单与动态路由，避免同一页面重新登录时沿用旧权限菜单
    menuStore.clearMenus()
    removeDynamicRoutes()
    router.push('/login')
  } else if (command === 'profile') {
    router.push('/profile')
  } else if (command === 'switch') {
    roleDialog.loadingRoleId = null
    roleDialog.visible = true
  }
}

/** 切换进入系统的角色：后端换发新 token（旧 token 立即失效），整页刷新以重建菜单、权限与实时连接 */
async function switchRole(role) {
  if (!role || role.roleId === userStore.roleId || roleDialog.loadingRoleId) return
  roleDialog.loadingRoleId = role.roleId
  try {
    await userStore.switchRole(role.roleId)
    roleDialog.visible = false
    ElMessage.success(`已切换为「${role.roleName}」角色`)
    window.location.replace('/dashboard')
  } catch (e) {
    // 错误信息已由请求拦截器统一提示
  } finally {
    roleDialog.loadingRoleId = null
  }
}
</script>

<style scoped>
.app-layout {
  display: flex;
  height: 100vh;
  overflow: hidden;
}

.sidebar {
  width: var(--app-sidebar-width);
  background-color: #001529;
  transition: width 0.3s;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
}

.sidebar.collapsed {
  width: 64px;
}

.logo {
  height: var(--app-header-height);
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 20px;
  color: #fff;
  font-size: 17px;
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
  overflow: hidden;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
}

.logo-icon {
  font-size: 24px;
  color: var(--app-primary);
  flex-shrink: 0;
}

.side-menu {
  border-right: none;
  flex: 1;
  overflow-y: auto;
}

.menu-group-title {
  padding: 18px 20px 6px;
  font-size: 11px;
  color: #5c6b7f;
  letter-spacing: 1px;
}

.main-wrapper {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.header {
  height: var(--app-header-height);
  background: #fff;
  border-bottom: 1px solid var(--app-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 24px;
  flex-shrink: 0;
}

.header-left,
.header-right {
  display: flex;
  align-items: center;
  gap: 16px;
}

.collapse-btn {
  font-size: 20px;
  cursor: pointer;
  color: var(--app-text-secondary);
}

.status-indicator {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #909399;
  padding: 4px 10px;
  background: #f5f7fa;
  border-radius: 12px;
}

.status-indicator.online {
  color: #67c23a;
}

.status-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #c0c4cc;
}

.status-indicator.online .status-dot {
  background: #67c23a;
  box-shadow: 0 0 0 3px rgba(103, 194, 58, 0.15);
}

.user-info {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  color: var(--app-text-secondary);
}

.user-avatar {
  background: var(--app-primary);
  color: #fff;
}

.user-name {
  font-size: 14px;
}

.role-badge {
  font-weight: 500;
}

.role-dialog-tip {
  font-size: 13px;
  line-height: 1.7;
  color: #606266;
  background: #f5f7fa;
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 14px;
}

.role-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: 320px;
  overflow-y: auto;
}

.role-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid #e4e7ed;
  border-radius: 8px;
}

.role-row.current {
  border-color: #b3d8ff;
  background: #f0f8ff;
}

.role-row-main {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex-wrap: wrap;
}

.role-row-name {
  font-size: 14px;
  font-weight: 600;
  color: #303133;
}

.role-row-desc {
  font-size: 12px;
  color: #909399;
}

.content {
  flex: 1;
  overflow-y: auto;
  padding: 20px;
  background: var(--app-bg);
}

.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.2s ease;
}

.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}
</style>

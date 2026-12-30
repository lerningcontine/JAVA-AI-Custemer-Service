<template>
  <div class="error-page">
    <div class="error-code">403</div>
    <p class="error-desc">当前角色无权访问该页面</p>
    <p v-if="from" class="error-sub">访问地址：{{ from }}</p>
    <p class="error-tip">如需访问，请使用有权限的账号登录，或在顶栏「切换角色」中选择其他角色。</p>
    <div class="error-actions">
      <el-button type="primary" @click="goHome">返回首页</el-button>
      <el-button v-if="userStore.hasMultipleRoles" @click="goLogin">切换其他账号</el-button>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const from = computed(() => (typeof route.query.from === 'string' ? route.query.from : ''))

function goHome() {
  // '/' 会被路由守卫重定向到当前角色第一个有权限的菜单（或工作台）
  router.replace('/')
}

function goLogin() {
  userStore.clearSession()
  router.replace('/login')
}
</script>

<style scoped>
.error-page {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 0 24px;
  text-align: center;
  background: var(--app-bg);
}

.error-code {
  font-size: 120px;
  font-weight: 700;
  color: var(--app-primary);
  line-height: 1;
}

.error-desc {
  margin: 20px 0 8px;
  font-size: 20px;
  font-weight: 600;
  color: var(--app-text);
}

.error-sub {
  margin: 0 0 8px;
  font-size: 13px;
  color: var(--app-text-secondary);
  word-break: break-all;
}

.error-tip {
  margin: 0 0 28px;
  font-size: 14px;
  color: var(--app-text-secondary);
}

.error-actions {
  display: flex;
  gap: 12px;
}
</style>

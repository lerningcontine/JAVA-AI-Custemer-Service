<template>
  <AuthLayout>
    <div class="auth-header">
      <h1>欢迎登录</h1>
      <p>请使用您的账号登录工作台</p>
    </div>

    <el-form ref="formRef" :model="form" :rules="rules" size="large" @keyup.enter="handleLogin">
      <el-form-item prop="username">
        <el-input
          v-model="form.username"
          placeholder="请输入用户名"
          :prefix-icon="User"
          clearable
        />
      </el-form-item>
      <el-form-item prop="password">
        <el-input
          v-model="form.password"
          type="password"
          placeholder="请输入密码"
          :prefix-icon="Lock"
          show-password
          clearable
        />
      </el-form-item>

      <div class="form-options">
        <el-checkbox v-model="rememberMe">记住账号</el-checkbox>
        <el-link type="primary" underline="never" @click="notifyAdmin">忘记密码？</el-link>
      </div>

      <el-form-item>
        <el-button type="primary" class="submit-btn" :loading="loading" @click="handleLogin">
          登 录
        </el-button>
      </el-form-item>
    </el-form>

    <div class="auth-footer">
      还没有账号？
      <el-link type="primary" underline="never" @click="router.push('/register')">立即注册</el-link>
    </div>

    <!-- 一个账号拥有多个角色时，登录成功后选择以哪个角色进入系统 -->
    <el-dialog
      v-model="roleDialog.visible"
      title="选择进入系统的角色"
      width="460px"
      :show-close="false"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
      align-center
      append-to-body
    >
      <div class="role-dialog-tip">
        账号 <b>{{ roleDialog.userName }}</b> 已分配多个角色，请选择本次进入系统使用的角色：
      </div>
      <div class="role-list">
        <div
          v-for="r in roleDialog.roles"
          :key="r.roleId"
          class="role-card"
          :class="{ active: r.roleId === userStore.roleId }"
          @click="chooseRole(r)"
        >
          <div class="role-main">
            <div class="role-title">
              <span class="role-name">{{ r.roleName }}</span>
              <el-tag v-if="r.roleId === userStore.roleId" size="small" type="success" effect="light">默认</el-tag>
            </div>
            <div class="role-desc">{{ r.description || r.roleCode }}</div>
          </div>
          <el-button
            size="small"
            type="primary"
            :plain="r.roleId !== userStore.roleId"
            :loading="roleDialog.loadingRoleId === r.roleId"
            @click.stop="chooseRole(r)"
          >
            {{ r.roleId === userStore.roleId ? '直接进入' : '以此角色进入' }}
          </el-button>
        </div>
      </div>
      <template #footer>
        <el-button link type="info" :disabled="!!roleDialog.loadingRoleId" @click="cancelRoleChoose">退出登录</el-button>
      </template>
    </el-dialog>
  </AuthLayout>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { User, Lock } from '@element-plus/icons-vue'
import AuthLayout from '@/layout/AuthLayout.vue'
import { useUserStore } from '@/stores/user'
import { authApi } from '@/api/auth'
import { getRememberedUsername, setRememberedUsername } from '@/utils/auth'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const formRef = ref(null)
const loading = ref(false)
const rememberMe = ref(false)
const form = reactive({ username: '', password: '' })

// 角色选择对话框（账号拥有多个角色时展示）
const roleDialog = reactive({ visible: false, userName: '', roles: [], loadingRoleId: null })

const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

function resolveTarget() {
  const redirect = route.query.redirect
  return typeof redirect === 'string' && redirect.startsWith('/') && !redirect.startsWith('//')
    ? redirect
    : '/dashboard'
}

onMounted(() => {
  const saved = getRememberedUsername()
  form.username = saved || ''
  rememberMe.value = !!saved
})

async function handleLogin() {
  await formRef.value?.validate(async (valid) => {
    if (!valid) return
    loading.value = true
    try {
      const res = await userStore.login(form.username, form.password)
      if (rememberMe.value) {
        setRememberedUsername(form.username)
      } else {
        setRememberedUsername('')
      }
      const roles = res?.data?.roles || []
      if (roles.length > 1) {
        // 多角色：由用户选择以哪个角色进入系统（默认已用排序最靠前的角色签发 token）
        roleDialog.userName = res.data.nickname || res.data.username
        roleDialog.roles = roles
        roleDialog.loadingRoleId = null
        roleDialog.visible = true
        return
      }
      ElMessage.success('登录成功')
      router.push(resolveTarget())
    } catch (error) {
      // 错误信息已由请求拦截器统一提示
    } finally {
      loading.value = false
    }
  })
}

async function chooseRole(role) {
  if (roleDialog.loadingRoleId) return
  if (role.roleId === userStore.roleId) {
    roleDialog.visible = false
    ElMessage.success(`已以「${role.roleName}」角色进入系统`)
    router.push(resolveTarget())
    return
  }
  roleDialog.loadingRoleId = role.roleId
  try {
    await userStore.switchRole(role.roleId)
    roleDialog.visible = false
    ElMessage.success(`已以「${role.roleName}」角色进入系统`)
    router.push(resolveTarget())
  } catch (e) {
    // 错误信息已由请求拦截器统一提示
  } finally {
    roleDialog.loadingRoleId = null
  }
}

async function cancelRoleChoose() {
  roleDialog.visible = false
  // 吊销刚签发的默认角色会话并清除本地凭证，回到登录表单
  try {
    await authApi.logout()
  } catch (e) {
    // ignore
  }
  userStore.clearSession()
  form.password = ''
}

function notifyAdmin() {
  ElMessage.info('请联系管理员重置密码')
}
</script>

<style scoped>
.auth-header {
  margin-bottom: 24px;
}

.auth-header h1 {
  margin: 0 0 8px;
  font-size: 28px;
  color: var(--app-text);
}

.auth-header p {
  margin: 0;
  color: var(--app-text-secondary);
  font-size: 14px;
}

.form-options {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: -6px 0 20px;
}

.submit-btn {
  width: 100%;
}

.auth-footer {
  margin-top: 24px;
  text-align: center;
  font-size: 14px;
  color: var(--app-text-secondary);
}

.role-dialog-tip {
  font-size: 13px;
  line-height: 1.6;
  color: #606266;
  margin-bottom: 14px;
}

.role-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: 360px;
  overflow-y: auto;
}

.role-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid #e4e7ed;
  border-radius: 10px;
  cursor: pointer;
  transition: border-color 0.2s, background 0.2s;
}

.role-card:hover {
  border-color: #b3d8ff;
  background: #f5faff;
}

.role-card.active {
  border-color: #409eff;
  background: #f0f8ff;
}

.role-main {
  min-width: 0;
}

.role-title {
  display: flex;
  align-items: center;
  gap: 8px;
}

.role-name {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
}

.role-desc {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.5;
  color: #909399;
}
</style>

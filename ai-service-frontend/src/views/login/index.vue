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
  </AuthLayout>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { User, Lock } from '@element-plus/icons-vue'
import AuthLayout from '@/layout/AuthLayout.vue'
import { useUserStore } from '@/stores/user'

const REMEMBER_KEY = 'ai-cs-remember-username'
const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const formRef = ref(null)
const loading = ref(false)
const rememberMe = ref(false)
const form = reactive({ username: '', password: '' })

const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

onMounted(() => {
  const saved = localStorage.getItem(REMEMBER_KEY)
  if (saved) {
    form.username = saved
    rememberMe.value = true
  }
})

async function handleLogin() {
  await formRef.value?.validate(async (valid) => {
    if (!valid) return
    loading.value = true
    try {
      await userStore.login(form.username, form.password)
      if (rememberMe.value) {
        localStorage.setItem(REMEMBER_KEY, form.username)
      } else {
        localStorage.removeItem(REMEMBER_KEY)
      }
      ElMessage.success('登录成功')
      const redirect = route.query.redirect
      const target = typeof redirect === 'string' && redirect.startsWith('/') && !redirect.startsWith('//')
        ? redirect
        : '/dashboard'
      router.push(target)
    } catch (error) {
      // 错误信息已由请求拦截器统一提示
    } finally {
      loading.value = false
    }
  })
}

function notifyAdmin() {
  ElMessage.info('请联系管理员重置密码')
}
</script>

<style scoped>
.auth-header {
  margin-bottom: 32px;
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
</style>

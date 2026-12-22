<template>
  <AuthLayout>
    <div class="auth-header">
      <h1>创建账号</h1>
      <p>填写以下信息，快速加入智能客服工作台</p>
    </div>

    <el-form ref="formRef" :model="form" :rules="rules" size="large" @keyup.enter="handleRegister">
      <el-form-item prop="username">
        <el-input
          v-model="form.username"
          placeholder="请输入用户名（3-20 位）"
          :prefix-icon="User"
          clearable
        />
      </el-form-item>
      <el-form-item prop="nickname">
        <el-input
          v-model="form.nickname"
          placeholder="请输入昵称（选填）"
          :prefix-icon="User"
          clearable
        />
      </el-form-item>
      <el-form-item prop="email">
        <el-input
          v-model="form.email"
          placeholder="请输入邮箱（选填）"
          :prefix-icon="Message"
          clearable
        />
      </el-form-item>
      <el-form-item prop="phone">
        <el-input
          v-model="form.phone"
          placeholder="请输入手机号（选填）"
          :prefix-icon="Iphone"
          clearable
        />
      </el-form-item>
      <el-form-item prop="password">
        <el-input
          v-model="form.password"
          type="password"
          placeholder="请输入密码（至少 6 位）"
          :prefix-icon="Lock"
          show-password
          clearable
        />
      </el-form-item>
      <el-form-item prop="confirmPassword">
        <el-input
          v-model="form.confirmPassword"
          type="password"
          placeholder="请再次输入密码"
          :prefix-icon="Lock"
          show-password
          clearable
        />
      </el-form-item>

      <!-- 密码强度提示 -->
      <div class="password-strength" v-if="form.password">
        <span class="strength-label">密码强度：</span>
        <div class="strength-bars">
          <span v-for="n in 3" :key="n" :class="{ active: passwordStrength >= n }" :style="{ background: strengthColor }"></span>
        </div>
        <span class="strength-text" :style="{ color: strengthColor }">{{ strengthText }}</span>
      </div>

      <el-form-item prop="agreement" class="agreement-item">
        <el-checkbox v-model="form.agreement">
          我已阅读并同意
          <el-link type="primary" underline="never" @click.stop>《用户协议》</el-link>
          和
          <el-link type="primary" underline="never" @click.stop>《隐私政策》</el-link>
        </el-checkbox>
      </el-form-item>

      <el-form-item>
        <el-button type="primary" class="submit-btn" :loading="loading" @click="handleRegister">
          注 册
        </el-button>
      </el-form-item>
    </el-form>

    <div class="auth-footer">
      已有账号？
      <el-link type="primary" underline="never" @click="router.push('/login')">返回登录</el-link>
    </div>
  </AuthLayout>
</template>

<script setup>
import { ref, reactive, computed } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { User, Lock, Message, Iphone } from '@element-plus/icons-vue'
import AuthLayout from '@/layout/AuthLayout.vue'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const userStore = useUserStore()

const formRef = ref(null)
const loading = ref(false)
const form = reactive({
  username: '',
  nickname: '',
  email: '',
  phone: '',
  password: '',
  confirmPassword: '',
  agreement: false
})

// 确认密码一致性校验
const validateConfirm = (rule, value, callback) => {
  if (value !== form.password) {
    callback(new Error('两次输入的密码不一致'))
  } else {
    callback()
  }
}

const rules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { min: 3, max: 20, message: '长度在 3 到 20 个字符', trigger: 'blur' }
  ],
  email: [
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, max: 20, message: '密码长度在 6 到 20 位', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    { validator: validateConfirm, trigger: 'blur' }
  ],
  agreement: [
    { validator: (rule, value, callback) => value ? callback() : callback(new Error('请先同意用户协议')), trigger: 'change' }
  ]
}

// 密码强度：按长度与字符种类综合评分
const passwordStrength = computed(() => {
  const pwd = form.password
  if (!pwd) return 0
  let score = 0
  if (pwd.length >= 6) score++
  if (pwd.length >= 10) score++
  if (/[a-z]/.test(pwd) && /[A-Z]/.test(pwd)) score++
  if (/\d/.test(pwd)) score++
  if (/[^a-zA-Z0-9]/.test(pwd)) score++
  return Math.min(3, Math.max(1, Math.ceil(score / 2)))
})

const strengthText = computed(() => ['弱', '中', '强'][passwordStrength.value - 1] || '')
const strengthColor = computed(() => ['#f56c6c', '#e6a23c', '#67c23a'][passwordStrength.value - 1] || '#909399')

async function handleRegister() {
  await formRef.value?.validate(async (valid) => {
    if (!valid) return
    loading.value = true
    try {
      const { username, email, password, nickname, phone } = form
      // 后端 SysUser 用 passwordHash 字段接收明文密码，Service 内部再做 BCrypt 加密
      await userStore.register({
        username,
        passwordHash: password,
        nickname: nickname || username,
        email,
        phone: phone || ''
      })
      ElMessage.success('注册成功，请登录')
      router.push('/login')
    } catch (error) {
      // 错误信息已由请求拦截器统一提示
    } finally {
      loading.value = false
    }
  })
}
</script>

<style scoped>
.auth-header {
  margin-bottom: 28px;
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

.password-strength {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: -8px 0 18px;
  font-size: 12px;
}

.strength-label {
  color: var(--app-text-secondary);
}

.strength-bars {
  display: flex;
  gap: 4px;
  flex: 1;
}

.strength-bars span {
  flex: 1;
  height: 4px;
  border-radius: 2px;
  background: #e4e7ed;
  transition: background 0.3s;
}

.strength-bars span.active {
  background: #909399;
}

.strength-text {
  min-width: 24px;
}

.agreement-item :deep(.el-form-item__content) {
  line-height: 1.5;
}

.submit-btn {
  width: 100%;
}

.auth-footer {
  margin-top: 20px;
  text-align: center;
  font-size: 14px;
  color: var(--app-text-secondary);
}
</style>

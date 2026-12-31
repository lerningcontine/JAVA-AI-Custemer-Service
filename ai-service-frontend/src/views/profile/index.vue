<template>
  <div class="profile-page" v-loading="loading">
    <el-row :gutter="16">
      <!-- 用户卡片 -->
      <el-col :xs="24" :md="8">
        <el-card shadow="never" class="profile-card">
          <div class="profile-avatar">
            <el-avatar :size="80" class="avatar">{{ displayName.charAt(0) }}</el-avatar>
            <h3>{{ displayName }}</h3>
            <p>{{ profile.email || '未填写邮箱' }}</p>
            <el-tag v-if="userStore.roleName" type="success" size="small" effect="light">{{ userStore.roleName }}</el-tag>
          </div>
          <div class="profile-stats">
            <div>
              <div class="ps-value">{{ userStore.roleName || '-' }}</div>
              <div class="ps-label">当前角色</div>
            </div>
            <div>
              <div class="ps-value">{{ roleCount }}</div>
              <div class="ps-label">拥有角色</div>
            </div>
            <div>
              <div class="ps-value">{{ joinDays }}</div>
              <div class="ps-label">注册天数</div>
            </div>
          </div>
        </el-card>
      </el-col>

      <!-- 基本信息 -->
      <el-col :xs="24" :md="16">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>基本信息</span>
              <div class="account-actions">
                <el-button type="primary" :icon="Edit" @click="openEdit">修改资料</el-button>
                <el-button :icon="Lock" @click="openPassword">修改密码</el-button>
              </div>
            </div>
          </template>
          <el-descriptions :column="2" border>
            <el-descriptions-item label="用户ID">{{ profile.id || '-' }}</el-descriptions-item>
            <el-descriptions-item label="用户名">{{ profile.username || '-' }}</el-descriptions-item>
            <el-descriptions-item label="昵称">{{ profile.nickname || '-' }}</el-descriptions-item>
            <el-descriptions-item label="真实姓名">{{ profile.realName || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="邮箱">{{ profile.email || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="手机号">{{ profile.phone || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="账号状态">
              <el-tag :type="isNormal ? 'success' : 'danger'" size="small">{{ isNormal ? '正常' : '异常' }}</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="注册时间">{{ formatTime(profile.createdAt) }}</el-descriptions-item>
            <el-descriptions-item label="最后登录" :span="2">{{ formatTime(profile.lastLoginTime) }}</el-descriptions-item>
          </el-descriptions>
        </el-card>
      </el-col>
    </el-row>

    <!-- 修改资料 -->
    <el-dialog v-model="editDialog.visible" title="修改资料" width="460px" append-to-body @closed="resetEditForm">
      <el-form ref="editFormRef" :model="editDialog.form" :rules="editRules" label-width="84px">
        <el-form-item label="用户名">
          <el-input :model-value="profile.username" disabled />
        </el-form-item>
        <el-form-item label="昵称" prop="nickname">
          <el-input v-model="editDialog.form.nickname" maxlength="30" show-word-limit placeholder="请输入昵称" />
        </el-form-item>
        <el-form-item label="真实姓名" prop="realName">
          <el-input v-model="editDialog.form.realName" maxlength="30" placeholder="选填" />
        </el-form-item>
        <el-form-item label="邮箱" prop="email">
          <el-input v-model="editDialog.form.email" maxlength="128" placeholder="选填" />
        </el-form-item>
        <el-form-item label="手机号" prop="phone">
          <el-input v-model="editDialog.form.phone" maxlength="20" placeholder="选填" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="editDialog.saving" @click="submitEdit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 修改密码 -->
    <el-dialog v-model="pwdDialog.visible" title="修改密码" width="460px" append-to-body @closed="resetPwdForm">
      <div class="pwd-tip">修改成功后当前账号的全部登录会话将失效，需要使用新密码重新登录。</div>
      <el-form ref="pwdFormRef" :model="pwdDialog.form" :rules="pwdRules" label-width="84px">
        <el-form-item label="原密码" prop="oldPassword">
          <el-input v-model="pwdDialog.form.oldPassword" type="password" show-password maxlength="20" placeholder="请输入原密码" />
        </el-form-item>
        <el-form-item label="新密码" prop="newPassword">
          <el-input v-model="pwdDialog.form.newPassword" type="password" show-password maxlength="20" placeholder="6~20 位" />
        </el-form-item>
        <el-form-item label="确认密码" prop="confirmPassword">
          <el-input v-model="pwdDialog.form.confirmPassword" type="password" show-password maxlength="20" placeholder="请再次输入新密码" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="pwdDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="pwdDialog.saving" @click="submitPassword">确定修改</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Edit, Lock } from '@element-plus/icons-vue'
import { authApi } from '@/api/auth'
import { useUserStore } from '@/stores/user'
import { useMenuStore } from '@/stores/menu'

const router = useRouter()
const userStore = useUserStore()
const menuStore = useMenuStore()

const loading = ref(false)
const profile = ref({
  id: '',
  username: '',
  nickname: '',
  realName: '',
  email: '',
  phone: '',
  status: 0,
  createdAt: null,
  lastLoginTime: null
})

const displayName = computed(() => profile.value.nickname || profile.value.username || userStore.userName)
const isNormal = computed(() => profile.value.status === undefined || profile.value.status === null || profile.value.status === 0)
const roleCount = computed(() => (userStore.roles?.length || 0) || 1)
const joinDays = computed(() => {
  if (!profile.value.createdAt) return 0
  const diff = Date.now() - new Date(profile.value.createdAt).getTime()
  if (Number.isNaN(diff)) return 0
  return Math.max(1, Math.floor(diff / 86400000))
})

function formatTime(time) {
  if (!time) return '-'
  const d = new Date(time)
  return Number.isNaN(d.getTime()) ? '-' : d.toLocaleString('zh-CN')
}

async function loadProfile() {
  loading.value = true
  try {
    const res = await authApi.getMe()
    if (res?.data) {
      profile.value = { ...profile.value, ...res.data }
      userStore.mergeProfile(res.data)
    }
  } catch (e) {
    // 请求拦截器已提示错误；保留 store 中的基础信息兜底展示
    profile.value = {
      ...profile.value,
      id: userStore.userId || '',
      username: userStore.userInfo?.username || '',
      nickname: userStore.userInfo?.nickname || '',
      email: userStore.userInfo?.email || '',
      phone: userStore.userInfo?.phone || ''
    }
  } finally {
    loading.value = false
  }
}

// ---------------- 修改资料 ----------------
const editFormRef = ref()
const editDialog = reactive({ visible: false, saving: false, form: { nickname: '', realName: '', email: '', phone: '' } })
const editRules = {
  nickname: [
    { required: true, message: '请输入昵称', trigger: 'blur' },
    { max: 30, message: '昵称不能超过 30 个字符', trigger: 'blur' }
  ],
  email: [{ pattern: /^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/, message: '邮箱格式不正确', trigger: 'blur' }],
  phone: [{ pattern: /^[0-9+-]{5,20}$/, message: '手机号格式不正确', trigger: 'blur' }]
}

function openEdit() {
  editDialog.form = {
    nickname: profile.value.nickname || '',
    realName: profile.value.realName || '',
    email: profile.value.email || '',
    phone: profile.value.phone || ''
  }
  editDialog.visible = true
}
function resetEditForm() {
  editFormRef.value?.clearValidate()
}
async function submitEdit() {
  try {
    await editFormRef.value.validate()
  } catch {
    return
  }
  editDialog.saving = true
  try {
    const res = await authApi.updateProfile({ ...editDialog.form })
    if (res?.data) {
      profile.value = { ...profile.value, ...res.data }
      userStore.mergeProfile(res.data)
    }
    ElMessage.success('资料已保存')
    editDialog.visible = false
  } catch {
    // 业务校验失败（如邮箱格式、邮箱已被占用）已由请求拦截器提示，保持弹窗打开便于修改
  } finally {
    editDialog.saving = false
  }
}

// ---------------- 修改密码 ----------------
const pwdFormRef = ref()
const pwdDialog = reactive({ visible: false, saving: false, form: { oldPassword: '', newPassword: '', confirmPassword: '' } })
const pwdRules = {
  oldPassword: [{ required: true, message: '请输入原密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 6, max: 20, message: '新密码长度需为 6~20 位', trigger: 'blur' },
    {
      validator: (rule, value, callback) => {
        if (value && value === pwdDialog.form.oldPassword) callback(new Error('新密码不能与原密码相同'))
        else callback()
      },
      trigger: 'blur'
    }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入新密码', trigger: 'blur' },
    {
      validator: (rule, value, callback) => {
        if (value !== pwdDialog.form.newPassword) callback(new Error('两次输入的密码不一致'))
        else callback()
      },
      trigger: 'blur'
    }
  ]
}

function openPassword() {
  pwdDialog.form = { oldPassword: '', newPassword: '', confirmPassword: '' }
  pwdDialog.visible = true
}
function resetPwdForm() {
  pwdFormRef.value?.clearValidate()
}
async function submitPassword() {
  try {
    await pwdFormRef.value.validate()
  } catch {
    return
  }
  pwdDialog.saving = true
  try {
    await authApi.changePassword(pwdDialog.form.oldPassword, pwdDialog.form.newPassword)
    pwdDialog.visible = false
    ElMessage.success('密码已修改，请使用新密码重新登录')
    // 后端已作废该账号全部会话：主动清理本地登录态并回到登录页
    userStore.clearSession()
    menuStore.clearMenus()
    router.replace('/login')
  } catch {
    // 原密码错误 / 新密码不符合规则等已由请求拦截器提示，保持弹窗打开
  } finally {
    pwdDialog.saving = false
  }
}

onMounted(loadProfile)
</script>

<style scoped>
.profile-card { text-align: center; }
.profile-avatar .avatar { background: var(--app-primary); color: #fff; font-size: 32px; }
.profile-avatar h3 { margin: 14px 0 4px; font-size: 18px; }
.profile-avatar p { margin: 0 0 10px; color: var(--app-text-secondary); font-size: 13px; }
.profile-stats { display: flex; justify-content: space-around; margin-top: 24px; padding-top: 20px; border-top: 1px solid var(--app-border); }
.ps-value { font-size: 16px; font-weight: 600; }
.ps-label { font-size: 12px; color: var(--app-text-secondary); margin-top: 4px; }
.card-header { display: flex; align-items: center; justify-content: space-between; }
.account-actions { display: flex; gap: 8px; }
.pwd-tip { margin-bottom: 14px; padding: 10px 12px; background: #fdf6ec; color: #b88230; border-radius: 6px; font-size: 12px; line-height: 1.6; }
</style>

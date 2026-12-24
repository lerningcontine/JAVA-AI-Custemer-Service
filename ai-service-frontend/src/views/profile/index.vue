<template>
  <div class="profile-page">
    <el-row :gutter="16">
      <!-- 用户卡片 -->
      <el-col :span="8">
        <el-card shadow="never" class="profile-card">
          <div class="profile-avatar">
            <el-avatar :size="80" class="avatar">{{ userStore.userName.charAt(0) }}</el-avatar>
            <h3>{{ userStore.userName }}</h3>
            <p>{{ userStore.userInfo?.email || '暂无邮箱' }}</p>
            <el-tag type="success" size="small" effect="light">在线</el-tag>
          </div>
          <div class="profile-stats">
            <div><div class="ps-value">0</div><div class="ps-label">参与会话</div></div>
            <div><div class="ps-value">0</div><div class="ps-label">服务评价</div></div>
            <div><div class="ps-value">{{ joinDays }}</div><div class="ps-label">在职天数</div></div>
          </div>
        </el-card>
      </el-col>

      <!-- 基本信息 -->
      <el-col :span="16">
        <el-card shadow="never">
          <template #header><span>基本信息</span></template>
          <el-descriptions :column="2" border>
            <el-descriptions-item label="用户ID">{{ userStore.userInfo?.id || '-' }}</el-descriptions-item>
            <el-descriptions-item label="用户名">{{ userStore.userInfo?.username || '-' }}</el-descriptions-item>
            <el-descriptions-item label="昵称">{{ userStore.userInfo?.nickname || '-' }}</el-descriptions-item>
            <el-descriptions-item label="真实姓名">{{ userStore.userInfo?.realName || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="邮箱">{{ userStore.userInfo?.email || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="手机号">{{ userStore.userInfo?.phone || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="部门ID">{{ userStore.userInfo?.deptId ?? '未分配' }}</el-descriptions-item>
            <el-descriptions-item label="账号状态">
              <el-tag :type="userStore.userInfo?.status === undefined || userStore.userInfo?.status === 0 ? 'success' : 'danger'" size="small">
                {{ userStore.userInfo?.status === undefined || userStore.userInfo?.status === 0 ? '正常' : '异常' }}
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="注册时间" :span="2">{{ formatTime(userStore.userInfo?.createdAt) }}</el-descriptions-item>
          </el-descriptions>

          <div class="account-actions">
            <el-button type="primary" :icon="Edit" @click="notify">修改资料</el-button>
            <el-button :icon="Lock" @click="notify">修改密码</el-button>
          </div>
          <div class="tip">
            <el-icon><InfoFilled /></el-icon>
            以上基础信息来自后端登录接口返回的 LoginResponse（token 中携带用户身份）。
          </div>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { ElMessage } from 'element-plus'
import { Edit, Lock, InfoFilled } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'

const userStore = useUserStore()

const joinDays = computed(() => {
  if (!userStore.userInfo?.createdAt) return 0
  const diff = Date.now() - new Date(userStore.userInfo.createdAt).getTime()
  return Math.max(1, Math.floor(diff / 86400000))
})

function formatTime(time) {
  if (!time) return '-'
  return new Date(time).toLocaleString('zh-CN')
}

function notify() {
  ElMessage.info('该功能待后端接口支持后开放')
}
</script>

<style scoped>
.profile-card { text-align: center; }
.profile-avatar .avatar { background: var(--app-primary); color: #fff; font-size: 32px; }
.profile-avatar h3 { margin: 14px 0 4px; font-size: 18px; }
.profile-avatar p { margin: 0 0 10px; color: var(--app-text-secondary); font-size: 13px; }
.profile-stats { display: flex; justify-content: space-around; margin-top: 24px; padding-top: 20px; border-top: 1px solid var(--app-border); }
.ps-value { font-size: 18px; font-weight: 600; }
.ps-label { font-size: 12px; color: var(--app-text-secondary); margin-top: 4px; }
.account-actions { margin-top: 20px; }
.tip { display: flex; align-items: center; gap: 8px; margin-top: 16px; padding: 12px; background: #f4f4f5; border-radius: 6px; font-size: 12px; color: #909399; }
.tip .el-icon { color: #409eff; flex-shrink: 0; }
</style>

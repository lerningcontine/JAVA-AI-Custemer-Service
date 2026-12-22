<template>
  <div class="human-page">
    <!-- 状态卡片 -->
    <el-row :gutter="16" class="status-row">
      <el-col :span="8">
        <el-card shadow="never" class="status-card">
          <div class="status-item">
            <div class="status-icon" style="background:#e6a23c"><el-icon><Clock /></el-icon></div>
            <div><div class="status-value">{{ queue.length }}</div><div class="status-label">等待接入</div></div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="never" class="status-card">
          <div class="status-item">
            <div class="status-icon" style="background:#67c23a"><el-icon><CircleCheck /></el-icon></div>
            <div><div class="status-value">{{ servedCount }}</div><div class="status-label">今日服务</div></div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="never" class="status-card">
          <div class="status-item">
            <div class="status-icon" style="background:#409eff"><el-icon><UserFilled /></el-icon></div>
            <div><div class="status-value">在线</div><div class="status-label">我的状态</div></div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>客户等待队列</span>
          <el-button size="small" :icon="Refresh" @click="refreshQueue">刷新</el-button>
        </div>
      </template>
      <el-table :data="queue" stripe v-loading="loading">
        <el-table-column prop="id" label="队列号" width="100" />
        <el-table-column prop="user" label="客户" width="120">
          <template #default="{ row }">
            <div class="cell-user"><el-avatar :size="28">{{ row.avatar }}</el-avatar>{{ row.user }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="channel" label="渠道" width="100">
          <template #default="{ row }"><el-tag size="small" effect="plain">{{ row.channel }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="question" label="咨询问题" />
        <el-table-column prop="level" label="优先级" width="100">
          <template #default="{ row }">
            <el-tag :type="row.level === '紧急' ? 'danger' : 'info'" size="small">{{ row.level }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="wait" label="等待时长" width="110" />
        <el-table-column label="操作" width="120" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" size="small" @click="accept(row)">接入</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!queue.length && !loading" description="当前没有等待的客户" />
    </el-card>

    <!-- 服务中的会话 -->
    <el-card shadow="never" class="active-card" v-if="activeSession">
      <template #header>
        <div class="card-header">
          <span>正在服务：{{ activeSession.user }}</span>
          <el-button type="danger" size="small" @click="endSession">结束会话</el-button>
        </div>
      </template>
      <div class="active-info">
        <el-descriptions :column="3" border size="small">
          <el-descriptions-item label="客户">{{ activeSession.user }}</el-descriptions-item>
          <el-descriptions-item label="渠道">{{ activeSession.channel }}</el-descriptions-item>
          <el-descriptions-item label="咨询问题">{{ activeSession.question }}</el-descriptions-item>
        </el-descriptions>
        <div class="active-tip">
          <el-icon><InfoFilled /></el-icon>
          人工客服对话界面待后端 human-customer-service 模块实现后接入实时通信能力。
        </div>
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Clock, CircleCheck, UserFilled, InfoFilled } from '@element-plus/icons-vue'
import { humanQueue } from '@/utils/mock'

const queue = ref([...humanQueue])
const loading = ref(false)
const servedCount = ref(12)
const activeSession = ref(null)

function refreshQueue() {
  loading.value = true
  setTimeout(() => {
    loading.value = false
    ElMessage.success('队列已刷新')
  }, 500)
}

function accept(row) {
  activeSession.value = row
  queue.value = queue.value.filter((q) => q.id !== row.id)
  ElMessage.success(`已接入客户 ${row.user}`)
}

async function endSession() {
  try {
    await ElMessageBox.confirm('确定要结束当前会话吗？', '提示', { type: 'warning' })
    servedCount.value++
    ElMessage.success('会话已结束')
    activeSession.value = null
  } catch (e) {
    // 用户取消
  }
}
</script>

<style scoped>
.status-row { margin-bottom: 16px; }
.status-card { margin-bottom: 4px; }
.status-item { display: flex; align-items: center; gap: 14px; }
.status-icon { width: 48px; height: 48px; border-radius: 10px; display: flex; align-items: center; justify-content: center; color: #fff; font-size: 20px; }
.status-value { font-size: 22px; font-weight: 600; }
.status-label { font-size: 13px; color: var(--app-text-secondary); margin-top: 2px; }
.card-header { display: flex; align-items: center; justify-content: space-between; }
.cell-user { display: flex; align-items: center; gap: 8px; }
.active-card { margin-top: 16px; }
.active-tip { display: flex; align-items: center; gap: 8px; margin-top: 16px; padding: 12px; background: #f4f4f5; border-radius: 6px; font-size: 13px; color: #606266; }
.active-tip .el-icon { color: #409eff; }
</style>

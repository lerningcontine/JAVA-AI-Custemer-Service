<template>
  <div class="dashboard" v-loading="loading">
    <!-- 欢迎横幅 -->
    <el-card class="welcome-card" shadow="never">
      <div class="welcome-inner">
        <div>
          <h2>你好，{{ userStore.userName }} 👋</h2>
          <p>欢迎使用 AI 智能客服工作台，今天也要高效服务每一位客户。</p>
        </div>
        <div class="welcome-date">
          <div class="date-day">{{ today }}</div>
          <div class="date-month">{{ monthText }}</div>
        </div>
      </div>
    </el-card>

    <!-- 统计卡片 -->
    <el-row :gutter="16" class="stat-row">
      <el-col :xs="24" :sm="12" :md="6" v-for="item in stats" :key="item.key">
        <el-card class="stat-card" shadow="hover">
          <div class="stat-item">
            <div class="stat-icon" :style="{ background: item.color }">
              <el-icon :size="22"><component :is="item.icon" /></el-icon>
            </div>
            <div class="stat-info">
              <div class="stat-value">{{ item.value }}</div>
              <div class="stat-title">{{ item.title }}</div>
            </div>
          </div>
          <div class="stat-trend" :class="item.trend >= 0 ? 'up' : 'down'">
            <el-icon><component :is="item.trend >= 0 ? 'Top' : 'Bottom'" /></el-icon>
            较昨日 {{ Math.abs(item.trend) }}%
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 趋势图 + 快捷入口 -->
    <el-row :gutter="16" class="content-row">
      <el-col :xs="24" :md="16">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>本周会话趋势</span>
              <el-radio-group v-model="chartMode" size="small">
                <el-radio-button value="all">全部</el-radio-button>
                <el-radio-button value="ai">AI</el-radio-button>
                <el-radio-button value="human">人工</el-radio-button>
              </el-radio-group>
            </div>
          </template>
          <div class="chart-wrap">
            <div class="chart-grid">
              <span v-for="n in 5" :key="n"></span>
            </div>
            <div class="bars">
              <div class="bar-group" v-for="(day, i) in trend.days" :key="day">
                <div class="bar-pair">
                  <div v-if="chartMode !== 'human'" class="bar ai" :style="{ height: barHeight(trend.aiSessions[i]) }" :title="`AI: ${trend.aiSessions[i]}`"></div>
                  <div v-if="chartMode !== 'ai'" class="bar human" :style="{ height: barHeight(trend.humanSessions[i]) }" :title="`人工: ${trend.humanSessions[i]}`"></div>
                </div>
                <span class="bar-label">{{ day }}</span>
              </div>
            </div>
            <div class="chart-legend">
              <span><i class="dot ai"></i> AI 会话</span>
              <span><i class="dot human"></i> 人工会话</span>
            </div>
          </div>
        </el-card>
      </el-col>
      <el-col :xs="24" :md="8">
        <el-card shadow="never" class="quick-card">
          <template #header><span>快捷入口</span></template>
          <div class="quick-list">
            <div class="quick-item" @click="router.push('/ai-chat')">
              <div class="quick-icon" style="background:#409eff"><el-icon><ChatDotRound /></el-icon></div>
              <div><div class="quick-title">开始 AI 对话</div><div class="quick-desc">智能应答，即刻响应</div></div>
              <el-icon class="quick-arrow"><ArrowRight /></el-icon>
            </div>
            <div class="quick-item" @click="router.push('/human-service')">
              <div class="quick-icon" style="background:#67c23a"><el-icon><Service /></el-icon></div>
              <div><div class="quick-title">人工客服台</div><div class="quick-desc">接入等待队列</div></div>
              <el-icon class="quick-arrow"><ArrowRight /></el-icon>
            </div>
            <div class="quick-item" @click="router.push('/sessions')">
              <div class="quick-icon" style="background:#e6a23c"><el-icon><Tickets /></el-icon></div>
              <div><div class="quick-title">查看会话记录</div><div class="quick-desc">回顾历史服务</div></div>
              <el-icon class="quick-arrow"><ArrowRight /></el-icon>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 最近会话 -->
    <el-card shadow="never" class="recent-card">
      <template #header>
        <div class="card-header">
          <span>最近会话</span>
          <el-link type="primary" underline="never" @click="router.push('/sessions')">查看全部</el-link>
        </div>
      </template>
      <el-table :data="recentSessions" size="small" stripe>
        <el-table-column prop="user" label="客户" width="120">
          <template #default="{ row }">
            <div class="cell-user"><el-avatar :size="26">{{ row.avatar }}</el-avatar>{{ row.user }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="type" label="类型" width="100">
          <template #default="{ row }"><el-tag :type="row.type === 'AI' ? 'primary' : 'success'" size="small">{{ row.type }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="question" label="咨询内容" />
        <el-table-column prop="status" label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small" effect="light">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="time" label="时间" width="170" />
      </el-table>
    </el-card>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { dashboardApi } from '@/api/dashboard'
import { dashboardStats, weeklyTrend, sessionList } from '@/utils/mock'

const router = useRouter()
const userStore = useUserStore()
const stats = ref(dashboardStats)
const trend = ref(weeklyTrend)
const recentSessions = ref(sessionList.slice(0, 5))
const chartMode = ref('all')
const loading = ref(false)

const now = new Date()
const today = now.getDate()
const monthText = `${now.getFullYear()}年${now.getMonth() + 1}月`
const maxValue = computed(() =>
  Math.max(1, ...trend.value.aiSessions, ...trend.value.humanSessions)
)

onMounted(async () => {
  loading.value = true
  try {
    const res = await dashboardApi.getDashboard()
    const data = res?.data
    // 后端接口当前返回 null 时保留演示数据，待后端填充 ReturnInformation.data 后自动生效
    if (!data || typeof data !== 'object') return
    if (Array.isArray(data.stats) && data.stats.length) stats.value = data.stats
    if (data.trend && typeof data.trend === 'object') {
      trend.value = { ...trend.value, ...data.trend }
    }
    if (Array.isArray(data.recentSessions)) recentSessions.value = data.recentSessions
  } catch (error) {
    // 接口异常时保留演示数据，不阻塞工作台渲染（401 已由响应拦截器统一处理）
  } finally {
    loading.value = false
  }
})

function barHeight(value) {
  return Math.max(8, (value / maxValue.value) * 100) + '%'
}

function statusType(status) {
  return { '已解决': 'success', '处理中': 'warning', '已关闭': 'info' }[status] || 'info'
}
</script>

<style scoped>
.welcome-card { background: linear-gradient(100deg, #1e3c72 0%, #2a5298 100%); border: none; color: #fff; margin-bottom: 16px; }
.welcome-inner { display: flex; align-items: center; justify-content: space-between; }
.welcome-card h2 { margin: 0 0 8px; font-size: 22px; font-weight: 600; }
.welcome-card p { margin: 0; color: rgba(255, 255, 255, 0.82); font-size: 14px; }
.welcome-date { text-align: center; line-height: 1; padding-right: 20px; }
.date-day { font-size: 44px; font-weight: 700; }
.date-month { font-size: 12px; color: rgba(255, 255, 255, 0.75); margin-top: 6px; }
.stat-row { margin-bottom: 16px; }
.stat-card { margin-bottom: 12px; }
.stat-item { display: flex; align-items: center; gap: 14px; }
.stat-icon { width: 52px; height: 52px; border-radius: 10px; display: flex; align-items: center; justify-content: center; color: #fff; flex-shrink: 0; }
.stat-value { font-size: 22px; font-weight: 600; color: var(--app-text); }
.stat-title { font-size: 13px; color: var(--app-text-secondary); margin-top: 2px; }
.stat-trend { margin-top: 14px; font-size: 12px; display: flex; align-items: center; gap: 2px; }
.stat-trend.up { color: #67c23a; }
.stat-trend.down { color: #f56c6c; }
.card-header { display: flex; align-items: center; justify-content: space-between; }
.content-row { margin-bottom: 16px; }
.chart-wrap { position: relative; height: 240px; padding-top: 10px; }
.chart-grid { position: absolute; inset: 10px 0 30px 0; display: flex; flex-direction: column; justify-content: space-between; }
.chart-grid span { border-top: 1px dashed #ebeef5; }
.bars { position: relative; height: 100%; display: flex; align-items: flex-end; justify-content: space-around; padding: 0 10px 30px; }
.bar-group { display: flex; flex-direction: column; align-items: center; height: 100%; justify-content: flex-end; flex: 1; }
.bar-pair { display: flex; align-items: flex-end; gap: 4px; height: 100%; width: 100%; justify-content: center; }
.bar { width: 16px; border-radius: 3px 3px 0 0; transition: height 0.4s ease; }
.bar.ai { background: #409eff; }
.bar.human { background: #67c23a; }
.bar-label { font-size: 12px; color: var(--app-text-secondary); margin-top: 8px; position: absolute; bottom: 0; }
.chart-legend { position: absolute; top: 0; right: 0; display: flex; gap: 16px; font-size: 12px; color: var(--app-text-secondary); }
.chart-legend .dot { display: inline-block; width: 8px; height: 8px; border-radius: 2px; margin-right: 4px; }
.dot.ai { background: #409eff; }
.dot.human { background: #67c23a; }
.quick-list { display: flex; flex-direction: column; gap: 6px; }
.quick-item { display: flex; align-items: center; gap: 12px; padding: 10px 8px; border-radius: 8px; cursor: pointer; transition: background 0.2s; }
.quick-item:hover { background: #f5f7fa; }
.quick-icon { width: 40px; height: 40px; border-radius: 8px; display: flex; align-items: center; justify-content: center; color: #fff; font-size: 18px; flex-shrink: 0; }
.quick-title { font-size: 14px; font-weight: 500; }
.quick-desc { font-size: 12px; color: var(--app-text-secondary); margin-top: 2px; }
.quick-arrow { margin-left: auto; color: #c0c4cc; }
.cell-user { display: flex; align-items: center; gap: 8px; }
</style>

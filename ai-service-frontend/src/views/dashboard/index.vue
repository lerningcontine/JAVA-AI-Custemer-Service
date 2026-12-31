<template>
  <div class="dashboard" v-loading="loading">
    <!-- 欢迎横幅 -->
    <el-card class="welcome-card" shadow="never">
      <div class="welcome-inner">
        <div>
          <h2>{{ greeting }}，{{ userStore.userName }} 👋</h2>
          <p v-if="canViewStats && todayInfo">
            今日已产生 <b>{{ todayInfo.totalSessions }}</b> 条会话（AI {{ todayInfo.aiSessions }} · 人工 {{ todayInfo.humanSessions }}），
            最近 7 天累计 {{ trend.total }} 条。
          </p>
          <p v-else>欢迎使用 AI 智能客服工作台，今天也要高效服务每一位客户。</p>
        </div>
        <div class="welcome-date">
          <div class="date-day">{{ todayDay }}</div>
          <div class="date-month">{{ dateText }} · {{ weekdayText }}</div>
        </div>
      </div>
    </el-card>

    <!-- 统计卡片（真实会话数据，需 sessions:view 权限） -->
    <el-row v-if="canViewStats" :gutter="16" class="stat-row">
      <el-col :xs="24" :sm="12" :md="6" v-for="item in statCards" :key="item.key">
        <el-card class="stat-card" shadow="hover">
          <div class="stat-top">
            <div class="stat-icon" :style="{ background: metaOf(item.key).color }">
              <el-icon :size="22"><component :is="metaOf(item.key).icon" /></el-icon>
            </div>
            <el-tooltip :content="item.tip || item.title" placement="top" :show-after="150">
              <span class="stat-title">{{ item.title }}<el-icon class="stat-info"><QuestionFilled /></el-icon></span>
            </el-tooltip>
          </div>
          <div class="stat-value">{{ item.value }}</div>
          <div class="stat-trend" :class="item.tone">
            <el-icon v-if="item.tone === 'good' || item.tone === 'bad'">
              <component :is="item.tone === 'good' ? 'Top' : 'Bottom'" />
            </el-icon>
            <span>{{ item.trendText || '—' }}</span>
          </div>
          <div class="stat-hint" :title="item.hint">{{ item.hint || '—' }}</div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 趋势图 + 快捷入口 -->
    <el-row :gutter="16" class="content-row">
      <el-col v-if="canViewStats" :xs="24" :md="16">
        <el-card shadow="never" class="chart-card" v-loading="overviewLoading">
          <template #header>
            <div class="card-header">
              <div class="card-title">
                <span>最近 7 天会话趋势</span>
                <span v-if="trend.rangeLabel" class="card-sub">{{ trend.rangeLabel }}</span>
              </div>
              <el-radio-group v-model="chartMode" size="small">
                <el-radio-button value="all">全部</el-radio-button>
                <el-radio-button value="ai">AI</el-radio-button>
                <el-radio-button value="human">人工</el-radio-button>
              </el-radio-group>
            </div>
          </template>
          <div class="chart-wrap">
            <div class="chart-body">
              <div class="chart-y">
                <span v-for="(t, i) in axisInfo.ticks" :key="t" :style="{ top: tickTop(i) }">{{ t }}</span>
              </div>
              <div class="chart-main">
                <div class="chart-grid">
                  <span v-for="(t, i) in axisInfo.ticks" :key="t" :class="{ base: i === axisInfo.ticks.length - 1 }"></span>
                </div>
                <div class="bars">
                  <el-tooltip
                    v-for="(day, i) in trend.days"
                    :key="day"
                    placement="top"
                    :show-after="60"
                    :disabled="!trend.days.length"
                  >
                    <template #content>
                      <div class="chart-tip">
                        <div class="chart-tip-title">{{ trend.weekdays[i] }} {{ day }}{{ i === lastIndex ? '（今天）' : '' }}</div>
                        <div><i class="dot ai"></i>AI 会话：{{ trend.aiSessions[i] }}</div>
                        <div><i class="dot human"></i>人工会话：{{ trend.humanSessions[i] }}</div>
                        <div class="chart-tip-total">合计：{{ trend.aiSessions[i] + trend.humanSessions[i] }} 条</div>
                      </div>
                    </template>
                    <div class="bar-group" :class="{ today: i === lastIndex }">
                      <div class="bar-pair">
                        <div
                          v-if="chartMode !== 'human'"
                          class="bar ai"
                          :style="{ height: barHeight(trend.aiSessions[i]) }"
                        >
                          <span v-if="trend.aiSessions[i] > 0" class="bar-val ai-text">{{ trend.aiSessions[i] }}</span>
                        </div>
                        <div
                          v-if="chartMode !== 'ai'"
                          class="bar human"
                          :style="{ height: barHeight(trend.humanSessions[i]) }"
                        >
                          <span v-if="trend.humanSessions[i] > 0" class="bar-val human-text">{{ trend.humanSessions[i] }}</span>
                        </div>
                      </div>
                    </div>
                  </el-tooltip>
                </div>
              </div>
            </div>
            <div class="chart-x">
              <div v-for="(day, i) in trend.days" :key="day" class="x-item" :class="{ today: i === lastIndex }">
                <span class="x-day">{{ day }}</span>
                <span class="x-week">{{ i === lastIndex ? '今天' : trend.weekdays[i] }}</span>
              </div>
            </div>
            <div class="chart-legend">
              <span v-if="chartMode !== 'human'"><i class="dot ai"></i>AI 会话 · 7 天共 {{ trend.aiTotal }} 条</span>
              <span v-if="chartMode !== 'ai'"><i class="dot human"></i>人工会话 · 7 天共 {{ trend.humanTotal }} 条</span>
              <span v-if="trend.total === 0" class="legend-empty">最近 7 天暂无会话数据</span>
            </div>
          </div>
        </el-card>
      </el-col>
      <el-col :xs="24" :md="canViewStats ? 8 : 24">
        <el-card shadow="never" class="quick-card">
          <template #header>
            <div class="card-header">
              <span>快捷入口</span>
            </div>
          </template>
          <div class="quick-list" :class="{ horizontal: !canViewStats }">
            <div class="quick-item" @click="router.push('/ai-chat')">
              <div class="quick-icon" style="background:#409eff"><el-icon><ChatDotRound /></el-icon></div>
              <div><div class="quick-title">开始 AI 对话</div><div class="quick-desc">智能应答，即刻响应</div></div>
              <el-icon class="quick-arrow"><ArrowRight /></el-icon>
            </div>
            <div v-if="menuStore.hasPermission('human-service:view')" class="quick-item" @click="router.push('/human-service')">
              <div class="quick-icon" style="background:#67c23a"><el-icon><Service /></el-icon></div>
              <div><div class="quick-title">人工客服台</div><div class="quick-desc">接入等待队列</div></div>
              <el-icon class="quick-arrow"><ArrowRight /></el-icon>
            </div>
            <div v-if="menuStore.hasPermission('sessions:view')" class="quick-item" @click="router.push('/sessions')">
              <div class="quick-icon" style="background:#e6a23c"><el-icon><Tickets /></el-icon></div>
              <div><div class="quick-title">查看会话记录</div><div class="quick-desc">回顾历史服务</div></div>
              <el-icon class="quick-arrow"><ArrowRight /></el-icon>
            </div>
            <div v-if="menuStore.hasPermission('profile:view')" class="quick-item" @click="router.push('/profile')">
              <div class="quick-icon" style="background:#909399"><el-icon><User /></el-icon></div>
              <div><div class="quick-title">个人中心</div><div class="quick-desc">维护资料与密码</div></div>
              <el-icon class="quick-arrow"><ArrowRight /></el-icon>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 普通用户（无 sessions:view 权限）的引导卡片 -->
    <el-card v-if="!canViewStats" shadow="never" class="guide-card">
      <template #header><span>你可以在这里做什么</span></template>
      <div class="guide-grid">
        <div class="guide-item">
          <div class="guide-icon" style="background:#ecf5ff;color:#409eff"><el-icon :size="22"><ChatDotRound /></el-icon></div>
          <div class="guide-title">AI 智能客服</div>
          <div class="guide-desc">基于企业知识库智能应答，支持多轮对话并展示参考知识来源。</div>
          <el-button type="primary" link @click="router.push('/ai-chat')">去提问 →</el-button>
        </div>
        <div class="guide-item">
          <div class="guide-icon" style="background:#f0f9eb;color:#67c23a"><el-icon :size="22"><Clock /></el-icon></div>
          <div class="guide-title">我的会话</div>
          <div class="guide-desc">在 AI 对话页可随时回看历史消息，支持重命名或删除自己的会话。</div>
          <el-button type="primary" link @click="router.push('/ai-chat')">查看会话 →</el-button>
        </div>
        <div class="guide-item">
          <div class="guide-icon" style="background:#f4f4f5;color:#909399"><el-icon :size="22"><User /></el-icon></div>
          <div class="guide-title">个人中心</div>
          <div class="guide-desc">维护昵称、邮箱与手机号，修改登录密码，保障账号安全。</div>
          <el-button type="primary" link @click="router.push('/profile')">完善资料 →</el-button>
        </div>
      </div>
    </el-card>

    <!-- 最近会话（真实会话记录，仅拥有 sessions:view 权限的角色可见） -->
    <el-card v-if="canViewStats" shadow="never" class="recent-card">
      <template #header>
        <div class="card-header">
          <span>最近会话</span>
          <el-link type="primary" underline="never" @click="router.push('/sessions')">查看全部</el-link>
        </div>
      </template>
      <el-table :data="recentSessions" size="small" stripe v-loading="recentLoading" empty-text="暂无会话记录">
        <el-table-column prop="userName" label="客户" width="150">
          <template #default="{ row }">
            <div class="cell-user"><el-avatar :size="26" class="recent-avatar">{{ initial(row.userName) }}</el-avatar>{{ row.userName || '—' }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="type" label="类型" width="90">
          <template #default="{ row }"><el-tag :type="row.type === 'AI' ? 'primary' : 'success'" size="small">{{ row.type === 'AI' ? 'AI' : '人工' }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="question" label="咨询内容" show-overflow-tooltip>
          <template #default="{ row }">{{ row.question || row.lastMessage || '—' }}</template>
        </el-table-column>
        <el-table-column prop="statusLabel" label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small" effect="light">{{ row.statusLabel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="updatedAt" label="时间" width="170">
          <template #default="{ row }">{{ formatTime(row.updatedAt) }}</template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { useMenuStore } from '@/stores/menu'
import { dashboardApi } from '@/api/dashboard'
import { aiApi } from '@/api/ai'

const router = useRouter()
const userStore = useUserStore()
const menuStore = useMenuStore()

// 运营统计与会话记录均基于跨客户的会话数据，需 sessions:view 权限（超管 / 管理员 / 客服默认拥有）
const canViewStats = computed(() => menuStore.hasPermission('sessions:view'))

const loading = ref(false)
const overviewLoading = ref(false)
const recentLoading = ref(false)

const PLACEHOLDER_STATS = [
  { key: 'sessions', title: '今日会话', value: '—', hint: '', tip: '今日新建的 AI 会话与人工客服会话总数', trendText: '加载中', tone: 'flat' },
  { key: 'users', title: '今日活跃用户', value: '—', hint: '', tip: '今日在 AI 或人工客服产生过会话的去重客户数', trendText: '加载中', tone: 'flat' },
  { key: 'resolve', title: 'AI 解决率', value: '—', hint: '', tip: '当日已产生消息的 AI 会话中，未转接人工客服的比例', trendText: '加载中', tone: 'flat' },
  { key: 'response', title: '平均响应', value: '—', hint: '', tip: '当日 AI 成功回复的平均耗时（越低越好）', trendText: '加载中', tone: 'flat' }
]
const stats = ref(PLACEHOLDER_STATS)
const statCards = computed(() => (stats.value && stats.value.length ? stats.value : PLACEHOLDER_STATS))

const emptyTrend = () => ({
  days: [], weekdays: [], aiSessions: [], humanSessions: [],
  aiTotal: 0, humanTotal: 0, total: 0, rangeLabel: ''
})
const trend = ref(emptyTrend())
const todayInfo = ref(null)
const recentSessions = ref([])
const chartMode = ref('all')

const now = new Date()
const todayDay = now.getDate()
const dateText = `${now.getFullYear()}年${now.getMonth() + 1}月`
const weekdayText = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'][now.getDay()]
const greeting = computed(() => {
  const h = new Date().getHours()
  if (h < 6) return '夜深了'
  if (h < 9) return '早上好'
  if (h < 12) return '上午好'
  if (h < 14) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
})

const STAT_META = {
  sessions: { icon: 'ChatDotRound', color: 'linear-gradient(135deg, #409eff, #2f7ee6)' },
  users: { icon: 'User', color: 'linear-gradient(135deg, #67c23a, #4fa52b)' },
  resolve: { icon: 'DataLine', color: 'linear-gradient(135deg, #e6a23c, #cf8a20)' },
  response: { icon: 'Timer', color: 'linear-gradient(135deg, #909399, #73767a)' }
}
function metaOf(key) {
  return STAT_META[key] || { icon: 'DataLine', color: '#409eff' }
}

// ---------- 图表坐标轴 ----------
const lastIndex = computed(() => Math.max(0, trend.value.days.length - 1))

const axisInfo = computed(() => {
  const mode = chartMode.value
  const values = []
  if (mode !== 'human') values.push(...(trend.value.aiSessions || []))
  if (mode !== 'ai') values.push(...(trend.value.humanSessions || []))
  const max = Math.max(1, ...values)
  if (!values.length) return { max: 4, ticks: [4, 3, 2, 1, 0] }
  for (const mag of [1, 10, 100, 1000, 10000, 100000]) {
    for (const base of [1, 2, 5]) {
      const step = base * mag
      const count = Math.ceil(max / step)
      if (count <= 4) {
        const ticks = Array.from({ length: count + 1 }, (_, i) => (count - i) * step)
        return { max: step * count, ticks }
      }
    }
  }
  return { max, ticks: [max, 0] }
})

function tickTop(i) {
  const n = axisInfo.value.ticks.length
  return n <= 1 ? '0%' : `${(i / (n - 1)) * 100}%`
}

function barHeight(value) {
  if (!value || value <= 0) return '0%'
  return `${Math.min(100, (value / axisInfo.value.max) * 100)}%`
}

onMounted(() => {
  if (!canViewStats.value) return
  loading.value = true
  Promise.all([loadOverview(), loadRecentSessions()]).finally(() => {
    loading.value = false
  })
})

// 工作台概览：今日指标 + 最近 7 天趋势（真实会话数据）
async function loadOverview() {
  overviewLoading.value = true
  try {
    const res = await dashboardApi.getOverview()
    const data = res?.data || {}
    if (Array.isArray(data.stats) && data.stats.length) stats.value = data.stats
    if (data.today && typeof data.today === 'object') todayInfo.value = data.today
    if (data.trend && typeof data.trend === 'object') trend.value = { ...emptyTrend(), ...data.trend }
  } catch (e) {
    // 接口异常时显示不可用占位，不阻塞工作台渲染（401/403 已由拦截器提示）
    stats.value = PLACEHOLDER_STATS.map((s) => ({ ...s, trendText: '数据暂不可用', hint: '' }))
    trend.value = emptyTrend()
  } finally {
    overviewLoading.value = false
  }
}

// 最近会话：取会话记录接口前 5 条（AI + 人工客服真实数据）
async function loadRecentSessions() {
  recentLoading.value = true
  try {
    const res = await aiApi.sessionRecords({ page: 1, size: 5 })
    const list = res?.data?.records
    recentSessions.value = Array.isArray(list) ? list : []
  } catch (e) {
    recentSessions.value = []
  } finally {
    recentLoading.value = false
  }
}

function statusType(status) {
  return { WAITING: 'warning', ACTIVE: 'primary', DONE: 'success', EMPTY: 'info', CLOSED: 'info' }[status] || 'info'
}

function formatTime(ms) {
  if (ms === null || ms === undefined || ms === '') return '—'
  const d = new Date(Number(ms))
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

function initial(name) {
  const text = String(name || '').trim()
  return text ? text.slice(0, 1).toUpperCase() : '?'
}
</script>

<style scoped>
.welcome-card {
  background: linear-gradient(105deg, #1e3c72 0%, #2a5298 55%, #3a6fc4 100%);
  border: none;
  color: #fff;
  margin-bottom: 16px;
  position: relative;
  overflow: hidden;
}
.welcome-card::after {
  content: '';
  position: absolute;
  right: -60px;
  top: -80px;
  width: 260px;
  height: 260px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(255, 255, 255, 0.16) 0%, rgba(255, 255, 255, 0) 70%);
  pointer-events: none;
}
.welcome-inner { display: flex; align-items: center; justify-content: space-between; position: relative; z-index: 1; }
.welcome-card h2 { margin: 0 0 8px; font-size: 22px; font-weight: 600; }
.welcome-card p { margin: 0; color: rgba(255, 255, 255, 0.85); font-size: 14px; }
.welcome-card p b { color: #ffd666; font-weight: 600; }
.welcome-date { text-align: center; line-height: 1; padding-right: 20px; }
.date-day { font-size: 44px; font-weight: 700; }
.date-month { font-size: 12px; color: rgba(255, 255, 255, 0.78); margin-top: 8px; }

.stat-row { margin-bottom: 16px; }
.stat-card { margin-bottom: 12px; border-radius: 10px; }
.stat-card :deep(.el-card__body) { padding: 16px 18px; }
.stat-top { display: flex; align-items: center; gap: 12px; }
.stat-icon {
  width: 44px; height: 44px; border-radius: 10px;
  display: flex; align-items: center; justify-content: center;
  color: #fff; flex-shrink: 0;
  box-shadow: 0 4px 10px rgba(0, 0, 0, 0.12);
}
.stat-title { display: inline-flex; align-items: center; gap: 4px; font-size: 13px; color: var(--app-text-secondary); cursor: help; }
.stat-info { font-size: 13px; color: var(--el-text-color-placeholder); }
.stat-value { font-size: 28px; font-weight: 600; color: var(--app-text); margin: 12px 0 6px; line-height: 1.1; font-variant-numeric: tabular-nums; }
.stat-trend { display: flex; align-items: center; gap: 3px; font-size: 12px; color: var(--app-text-secondary); }
.stat-trend.good { color: #67c23a; }
.stat-trend.bad { color: #f56c6c; }
.stat-trend.flat { color: var(--app-text-secondary); }
.stat-hint {
  margin-top: 6px; font-size: 12px; color: var(--app-text-secondary);
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}

.card-header { display: flex; align-items: center; justify-content: space-between; }
.card-title { display: flex; align-items: baseline; gap: 8px; }
.card-sub { font-size: 12px; color: var(--app-text-secondary); }

.content-row { margin-bottom: 16px; }
.chart-card { margin-bottom: 12px; }
.chart-wrap { padding-top: 18px; }
.chart-body { display: flex; height: 230px; }
.chart-y { position: relative; width: 36px; flex-shrink: 0; }
.chart-y span {
  position: absolute; right: 8px; transform: translateY(-50%);
  font-size: 11px; color: var(--app-text-secondary); line-height: 1;
  font-variant-numeric: tabular-nums;
}
.chart-main { position: relative; flex: 1; }
.chart-grid { position: absolute; inset: 0; display: flex; flex-direction: column; justify-content: space-between; pointer-events: none; }
.chart-grid span { border-top: 1px dashed var(--el-border-color-lighter); }
.chart-grid span.base { border-top-style: solid; border-top-color: var(--el-border-color); }
.bars { position: absolute; inset: 0; display: flex; justify-content: space-around; align-items: flex-end; }
.bar-group { flex: 1; height: 100%; display: flex; align-items: flex-end; justify-content: center; cursor: pointer; border-radius: 6px 6px 0 0; transition: background 0.2s; }
.bar-group:hover { background: rgba(64, 158, 255, 0.06); }
.bar-group.today { background: linear-gradient(to top, rgba(64, 158, 255, 0.07), rgba(64, 158, 255, 0)); }
.bar-pair { display: flex; align-items: flex-end; justify-content: center; gap: 10px; height: 100%; width: 100%; padding: 0 8px; }
.bar { width: 16px; border-radius: 4px 4px 0 0; position: relative; transition: height 0.45s ease; }
.bar.ai { background: linear-gradient(to top, #409eff, #79bbff); }
.bar.human { background: linear-gradient(to top, #67c23a, #95d475); }
.bar-val {
  position: absolute; top: -18px; left: 50%; transform: translateX(-50%);
  font-size: 11px; line-height: 1; white-space: nowrap; font-variant-numeric: tabular-nums;
}
.bar-val.ai-text { color: #409eff; }
.bar-val.human-text { color: #67c23a; }
.chart-x { display: flex; margin-left: 36px; padding-top: 8px; }
.x-item { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 2px; }
.x-day { font-size: 12px; color: var(--app-text-secondary); font-variant-numeric: tabular-nums; }
.x-week { font-size: 11px; color: var(--el-text-color-placeholder); }
.x-item.today .x-day { color: #409eff; font-weight: 600; }
.x-item.today .x-week { color: #409eff; }
.chart-legend { display: flex; align-items: center; gap: 20px; margin-top: 14px; padding-top: 12px; border-top: 1px solid var(--el-border-color-lighter); font-size: 12px; color: var(--app-text-secondary); }
.chart-legend .dot { display: inline-block; width: 8px; height: 8px; border-radius: 2px; margin-right: 6px; }
.legend-empty { color: var(--el-text-color-placeholder); }
.dot.ai { background: #409eff; }
.dot.human { background: #67c23a; }
.chart-tip { font-size: 12px; line-height: 1.8; }
.chart-tip-title { font-weight: 600; margin-bottom: 2px; }
.chart-tip-total { color: rgba(255, 255, 255, 0.75); border-top: 1px solid rgba(255, 255, 255, 0.2); margin-top: 4px; padding-top: 2px; }
.chart-tip .dot { display: inline-block; width: 7px; height: 7px; border-radius: 2px; margin-right: 6px; }

.quick-card { margin-bottom: 12px; }
.quick-list { display: flex; flex-direction: column; gap: 6px; }
.quick-list.horizontal { flex-direction: row; flex-wrap: wrap; }
.quick-list.horizontal .quick-item { flex: 1 1 240px; border: 1px solid var(--el-border-color-lighter); }
.quick-item { display: flex; align-items: center; gap: 12px; padding: 10px 10px; border-radius: 8px; cursor: pointer; transition: background 0.2s, transform 0.2s; }
.quick-item:hover { background: #f5f7fa; transform: translateX(2px); }
.quick-icon { width: 40px; height: 40px; border-radius: 8px; display: flex; align-items: center; justify-content: center; color: #fff; font-size: 18px; flex-shrink: 0; }
.quick-title { font-size: 14px; font-weight: 500; color: var(--app-text); }
.quick-desc { font-size: 12px; color: var(--app-text-secondary); margin-top: 2px; }
.quick-arrow { margin-left: auto; color: #c0c4cc; }

.cell-user { display: flex; align-items: center; gap: 8px; }
.recent-avatar { background: #409eff; color: #fff; font-size: 13px; flex-shrink: 0; }

.guide-card { margin-bottom: 16px; }
.guide-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 16px; }
.guide-item {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  padding: 18px;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  transition: box-shadow 0.2s, border-color 0.2s;
}
.guide-item:hover { border-color: var(--el-color-primary-light-5); box-shadow: 0 4px 14px rgba(64, 158, 255, 0.1); }
.guide-icon { width: 42px; height: 42px; border-radius: 10px; display: flex; align-items: center; justify-content: center; }
.guide-title { font-size: 15px; font-weight: 600; color: var(--app-text); }
.guide-desc { font-size: 13px; line-height: 1.6; color: var(--app-text-secondary); min-height: 42px; }
.guide-item :deep(.el-button) { padding: 0; }

@media (max-width: 768px) {
  .welcome-date { display: none; }
  .chart-body { height: 190px; }
  .guide-grid { grid-template-columns: 1fr; }
}
</style>

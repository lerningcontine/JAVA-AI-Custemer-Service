<template>
  <div class="sessions-page">
    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <div>
            <div class="card-title">会话记录</div>
            <div class="card-sub">汇总 AI 智能客服与人工客服的历史会话，可按客户、咨询内容、类型、状态与日期查询，并查看每次会话的完整对话内容</div>
          </div>
        </div>
      </template>

      <!-- 搜索栏 -->
      <div class="search-bar">
        <el-input
          v-model="query.keyword"
          placeholder="搜索客户 / 咨询内容 / 客服 / 会话编号"
          clearable
          :prefix-icon="Search"
          style="width: 280px"
          @keyup.enter="handleSearch"
        />
        <el-select v-model="query.type" placeholder="会话类型" clearable style="width: 140px">
          <el-option label="AI 智能客服" value="AI" />
          <el-option label="人工客服" value="HUMAN" />
        </el-select>
        <el-select v-model="query.status" placeholder="会话状态" clearable style="width: 140px">
          <el-option label="进行中（含排队）" value="OPEN" />
          <el-option label="已结束" value="ENDED" />
        </el-select>
        <el-date-picker
          v-model="query.dateRange"
          type="daterange"
          value-format="YYYY-MM-DD"
          range-separator="至"
          start-placeholder="开始日期"
          end-placeholder="结束日期"
          style="width: 260px"
        />
        <el-button type="primary" :icon="Search" :loading="loading" @click="handleSearch">查询</el-button>
        <el-button :icon="Refresh" @click="resetQuery">重置</el-button>
      </div>

      <!-- 表格 -->
      <el-table :data="records" stripe size="default" v-loading="loading" empty-text="暂无会话记录">
        <el-table-column prop="type" label="类型" width="76">
          <template #default="{ row }">
            <el-tag :type="row.type === 'AI' ? 'primary' : 'success'" size="small">{{ row.type === 'AI' ? 'AI' : '人工' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="userName" label="客户" width="140">
          <template #default="{ row }">
            <div class="cell-user">
              <el-avatar :size="26" class="user-avatar">{{ initial(row.userName) }}</el-avatar>
              <span class="ellipsis" :title="row.userName">{{ row.userName || '—' }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="agentName" label="人工客服" width="128">
          <template #default="{ row }">
            <span class="ellipsis muted" :title="row.agentName">{{ row.agentName || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="question" label="咨询内容" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ row.question || row.lastMessage || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="messageCount" label="消息数" width="76" align="center" />
        <el-table-column prop="statusLabel" label="状态" width="92">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small" effect="light">{{ row.statusLabel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="开始时间" width="150">
          <template #default="{ row }">
            <span :title="`开始 ${formatTime(row.createdAt)}，最近更新 ${formatTime(row.updatedAt)}`">{{ formatShort(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="72">
          <template #default="{ row }">
            <el-button link type="primary" @click="viewDetail(row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>

      <!-- 分页 -->
      <div class="pagination">
        <el-pagination
          v-model:current-page="page.current"
          v-model:page-size="page.size"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next, jumper"
          background
          @current-change="loadRecords"
          @size-change="handleSizeChange"
        />
      </div>
    </el-card>

    <!-- 详情弹窗 -->
    <el-dialog v-model="detail.visible" title="会话详情" width="760px" top="6vh" destroy-on-close>
      <div v-loading="detail.loading" class="detail-body">
        <template v-if="detail.data">
          <el-descriptions :column="2" border size="small">
            <el-descriptions-item label="会话类型">
              <el-tag :type="detail.data.type === 'AI' ? 'primary' : 'success'" size="small">{{ detail.data.type === 'AI' ? 'AI 智能客服' : '人工客服' }}</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="状态">
              <el-tag :type="statusType(detail.data.status)" size="small" effect="light">{{ detail.data.statusLabel }}</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="客户">{{ detail.data.userName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="人工客服">{{ detail.data.agentName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="消息数">{{ detail.data.messageCount }}</el-descriptions-item>
            <el-descriptions-item label="会话时长">{{ durationText }}</el-descriptions-item>
            <el-descriptions-item label="开始时间">{{ formatTime(detail.data.createdAt) }}</el-descriptions-item>
            <el-descriptions-item :label="detail.data.type === 'HUMAN' && detail.data.closedAt ? '结束时间' : '最近更新'">
              {{ formatTime(detail.data.type === 'HUMAN' && detail.data.closedAt ? detail.data.closedAt : detail.data.updatedAt) }}
            </el-descriptions-item>
            <el-descriptions-item label="会话编号" :span="2">
              <span class="mono">{{ detail.data.sessionId }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="咨询内容" :span="2">{{ detail.data.question || '—' }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.data.endedBy" label="结束方" :span="2">{{ endedByLabel(detail.data.endedBy) }}</el-descriptions-item>
          </el-descriptions>

          <div class="msg-title">对话内容（{{ messages.length }} 条）</div>
          <div v-if="!messages.length" class="msg-empty">该会话没有消息记录</div>
          <div v-else class="msg-list">
            <div v-for="(m, idx) in messages" :key="m.id ?? idx" class="msg-item" :class="'from-' + normalizeRole(m.senderRole)">
              <div class="msg-head">
                <el-tag :type="roleMeta(m.senderRole).tag" size="small" effect="plain">{{ roleMeta(m.senderRole).label }}</el-tag>
                <span class="msg-name">{{ m.senderName || '—' }}</span>
                <span class="msg-time">{{ formatTime(m.createdAt) }}</span>
              </div>
              <div class="msg-content">
                <span v-if="m.error" class="msg-error">（该条回答生成失败）</span>{{ m.content || '（空消息）' }}
              </div>
            </div>
          </div>
        </template>
        <el-empty v-else-if="!detail.loading" description="会话不存在或已被删除" />
      </div>
      <template #footer>
        <el-button @click="detail.visible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { Search, Refresh } from '@element-plus/icons-vue'
import { aiApi } from '@/api/ai'

const loading = ref(false)
const records = ref([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })

const query = reactive({ keyword: '', type: '', status: '', dateRange: [] })
const applied = reactive({ keyword: '', type: '', status: '', startDate: '', endDate: '' })

const detail = reactive({ visible: false, loading: false, data: null })

const messages = computed(() => (Array.isArray(detail.data?.messages) ? detail.data.messages : []))

const durationText = computed(() => {
  const d = detail.data
  if (!d || !d.createdAt) return '—'
  const end = d.type === 'HUMAN' && d.closedAt ? d.closedAt : d.updatedAt
  if (!end || end < d.createdAt) return '—'
  return formatDuration(end - d.createdAt)
})

function formatTime(ms) {
  if (ms === null || ms === undefined || ms === '') return '—'
  const d = new Date(Number(ms))
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

function formatShort(ms) {
  if (ms === null || ms === undefined || ms === '') return '—'
  const d = new Date(Number(ms))
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function formatDuration(ms) {
  const totalSeconds = Math.max(0, Math.round(ms / 1000))
  if (totalSeconds < 60) return `${totalSeconds} 秒`
  const minutes = Math.floor(totalSeconds / 60)
  const seconds = totalSeconds % 60
  if (minutes < 60) return `${minutes} 分 ${seconds} 秒`
  const hours = Math.floor(minutes / 60)
  return `${hours} 小时 ${minutes % 60} 分`
}

function initial(name) {
  const text = String(name || '').trim()
  return text ? text.slice(0, 1).toUpperCase() : '?'
}

function statusType(status) {
  return { WAITING: 'warning', ACTIVE: 'primary', DONE: 'success', EMPTY: 'info', CLOSED: 'info' }[status] || 'info'
}

function normalizeRole(role) {
  const r = String(role || '').toLowerCase()
  if (r === 'user' || r === 'customer') return 'user'
  if (r === 'ai' || r === 'assistant') return 'ai'
  if (r === 'agent') return 'agent'
  return 'system'
}

function roleMeta(role) {
  const map = {
    user: { label: '客户', tag: 'primary' },
    ai: { label: 'AI 助手', tag: 'success' },
    agent: { label: '人工客服', tag: 'warning' },
    system: { label: '系统', tag: 'info' }
  }
  return map[normalizeRole(role)] || { label: '其他', tag: 'info' }
}

function endedByLabel(value) {
  return { user: '客户结束', agent: '客服结束', system: '系统结束', admin: '管理员结束' }[value] || value
}

async function loadRecords() {
  loading.value = true
  try {
    const res = await aiApi.sessionRecords({
      keyword: applied.keyword || undefined,
      type: applied.type || undefined,
      status: applied.status || undefined,
      startDate: applied.startDate || undefined,
      endDate: applied.endDate || undefined,
      page: page.current,
      size: page.size
    })
    const data = res?.data || {}
    records.value = Array.isArray(data.records) ? data.records : []
    total.value = Number(data.total || 0)
  } catch (e) {
    records.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

function handleSearch() {
  applied.keyword = (query.keyword || '').trim()
  applied.type = query.type || ''
  applied.status = query.status || ''
  const range = Array.isArray(query.dateRange) ? query.dateRange : []
  applied.startDate = range[0] || ''
  applied.endDate = range[1] || ''
  page.current = 1
  loadRecords()
}

function resetQuery() {
  query.keyword = ''
  query.type = ''
  query.status = ''
  query.dateRange = []
  applied.keyword = ''
  applied.type = ''
  applied.status = ''
  applied.startDate = ''
  applied.endDate = ''
  page.current = 1
  page.size = 10
  loadRecords()
}

function handleSizeChange(size) {
  page.size = size
  page.current = 1
  loadRecords()
}

async function viewDetail(row) {
  detail.visible = true
  detail.loading = true
  detail.data = null
  try {
    const res = await aiApi.sessionRecordDetail(row.type, row.sessionId)
    detail.data = res?.data || null
  } catch (e) {
    detail.visible = false
  } finally {
    detail.loading = false
  }
}

onMounted(loadRecords)
</script>

<style scoped>
.card-header { display: flex; align-items: center; justify-content: space-between; }
.card-title { font-size: 16px; font-weight: 600; color: var(--app-text); }
.card-sub { font-size: 12px; color: var(--app-text-secondary); margin-top: 4px; }
.search-bar { display: flex; gap: 10px; flex-wrap: wrap; margin-bottom: 16px; }
.cell-user { display: flex; align-items: center; gap: 8px; min-width: 0; }
.user-avatar { flex-shrink: 0; background: #409eff; color: #fff; font-size: 13px; }
.ellipsis { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.muted { color: var(--app-text-secondary); }
.pagination { display: flex; justify-content: flex-end; margin-top: 16px; }
.detail-body { min-height: 120px; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 12px; word-break: break-all; }
.msg-title { margin: 18px 0 10px; font-size: 14px; font-weight: 600; color: var(--app-text); }
.msg-empty { color: var(--app-text-secondary); font-size: 13px; padding: 12px 0; }
.msg-list { max-height: 360px; overflow-y: auto; padding-right: 4px; display: flex; flex-direction: column; gap: 10px; }
.msg-item { border-radius: 8px; padding: 10px 12px; background: var(--el-fill-color-light, #f5f7fa); border: 1px solid var(--el-border-color-lighter, #ebeef5); }
.msg-item.from-user { background: #f4f8ff; }
.msg-item.from-ai { background: #f4fbf6; }
.msg-item.from-agent { background: #fff8f0; }
.msg-item.from-system { background: #f7f7f9; }
.msg-head { display: flex; align-items: center; gap: 8px; margin-bottom: 6px; font-size: 12px; }
.msg-name { font-weight: 500; color: var(--app-text); }
.msg-time { color: var(--app-text-secondary); margin-left: auto; }
.msg-content { font-size: 13px; line-height: 1.7; color: var(--app-text); white-space: pre-wrap; word-break: break-word; }
.msg-error { color: #f56c6c; }
</style>

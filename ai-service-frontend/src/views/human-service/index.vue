<template>
  <div class="workbench">
    <!-- 顶部：在线状态 -->
    <el-card shadow="never" class="wb-header-card">
      <div class="wb-header">
        <div class="wb-header-left">
          <div class="wb-title">
            <el-icon><Service /></el-icon>
            <span>人工客服工作台</span>
            <el-tag size="small" :type="wsConnected ? 'success' : 'danger'" effect="light">
              {{ wsConnected ? '实时连接正常' : '实时连接断开' }}
            </el-tag>
            <el-tag size="small" type="info" effect="plain">Netty WebSocket · 8031</el-tag>
          </div>
          <div class="wb-sub">
            {{ overview.agentName || '客服' }} · 每名客服最多同时接待 {{ overview.capacity || 10 }} 位客户 ·
            客户在 AI 问答中输入「转人工」后将自动分配给您
          </div>
        </div>
        <div class="wb-header-right">
          <el-tooltip :content="soundEnabled ? '新会话 / 新消息时会播放提示音，点击静音' : '已静音，点击开启提示音'" placement="bottom">
            <el-switch v-model="soundEnabled" inline-prompt active-text="提示音" inactive-text="静音" @change="onSoundToggle" />
          </el-tooltip>
          <el-button
            v-if="notifyPermission !== 'granted'"
            size="small"
            :icon="Bell"
            :disabled="notifyPermission === 'denied'"
            @click="requestDesktopNotify"
          >{{ notifyPermission === 'denied' ? '桌面通知被禁用' : '开启桌面通知' }}</el-button>
          <el-tag v-else size="small" type="success" effect="light">桌面通知已开启</el-tag>
          <span class="online-label">{{ online ? '在线接待中' : '已下线（不接收新客户）' }}</span>
          <el-switch v-model="online" :disabled="!wsConnected" @change="toggleOnline" />
          <el-button size="small" :icon="Refresh" @click="refreshAll">刷新</el-button>
        </div>
      </div>
    </el-card>

    <el-alert v-if="wsError" class="wb-alert" type="error" show-icon :closable="false" :title="wsError">
      <template #default>
        <el-button size="small" type="primary" plain @click="reconnectWs">重新连接</el-button>
      </template>
    </el-alert>

    <!-- 统计卡片 -->
    <el-row :gutter="16" class="wb-stats">
      <el-col :xs="12" :sm="8" v-for="card in statCards" :key="card.key">
        <el-card shadow="never" class="stat-card">
          <div class="stat-item">
            <div class="stat-icon" :style="{ background: card.color }">
              <el-icon><component :is="card.icon" /></el-icon>
            </div>
            <div>
              <div class="stat-value">{{ card.value }}</div>
              <div class="stat-label" :title="card.hint || ''">{{ card.label }}</div>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 主体：会话列表 + 聊天窗口 -->
    <el-row :gutter="16" class="wb-main">
      <el-col :xs="24" :md="8" class="wb-col">
        <el-card shadow="never" class="session-card">
          <template #header>
            <div class="card-head">
              <span>我的会话</span>
              <span class="card-count">{{ sessions.length }} 个</span>
            </div>
          </template>
          <div class="session-list">
            <div v-if="!sessions.length" class="session-empty">
              <el-icon><ChatLineRound /></el-icon>
              <p>暂无会话</p>
              <p class="session-empty-tip">保持在线，客户转人工后将自动接入</p>
            </div>
            <div
              v-for="s in sessions"
              :key="s.id"
              class="session-item"
              :class="{ active: s.id === activeId, 'has-unread': unreadMap[s.id] > 0 }"
              @click="selectSession(s)"
            >
              <el-badge :value="unreadMap[s.id] || 0" :hidden="!(unreadMap[s.id] > 0)" :max="99" class="session-badge">
                <el-avatar :size="34" class="session-avatar">{{ (s.userName || '客').slice(0, 1) }}</el-avatar>
              </el-badge>
              <div class="session-meta">
                <div class="session-row">
                  <span class="session-name">{{ s.userName || ('用户' + s.userId) }}</span>
                  <span class="session-tags">
                    <el-tag v-if="unreadMap[s.id] > 0" size="small" type="danger" effect="dark">
                      新 {{ unreadMap[s.id] }}
                    </el-tag>
                    <el-tag size="small" :type="s.status === 'ACTIVE' ? 'success' : 'info'" effect="light">
                      {{ s.status === 'ACTIVE' ? '进行中' : '已结束' }}
                    </el-tag>
                  </span>
                </div>
                <div class="session-preview">{{ s.lastMessage || s.question || '暂无消息' }}</div>
                <div class="session-time">{{ formatDateTime(s.updatedAt) }}</div>
              </div>
            </div>
          </div>
        </el-card>
      </el-col>

      <el-col :xs="24" :md="16" class="wb-col">
        <el-card v-if="activeSession" shadow="never" class="chat-card">
          <template #header>
            <div class="chat-head">
              <div class="chat-head-left">
                <el-avatar :size="30" class="session-avatar">{{ (activeSession.userName || '客').slice(0, 1) }}</el-avatar>
                <div class="chat-head-info">
                  <div class="chat-user">
                    {{ activeSession.userName || ('用户' + activeSession.userId) }}
                    <el-tag size="small" :type="activeSession.status === 'ACTIVE' ? 'success' : 'info'" effect="light">
                      {{ activeSession.status === 'ACTIVE' ? '服务中' : '已结束' }}
                    </el-tag>
                  </div>
                  <div class="chat-question" :title="activeSession.question">咨询：{{ activeSession.question || '—' }}</div>
                </div>
              </div>
              <div class="chat-head-right">
                <el-button
                  v-if="activeSession.status === 'ACTIVE'"
                  size="small"
                  type="danger"
                  plain
                  @click="endActiveSession"
                >结束会话</el-button>
              </div>
            </div>
          </template>

          <div class="chat-messages" ref="msgRef">
            <div v-if="messagesLoading" class="chat-loading">
              <el-icon class="is-loading"><Loading /></el-icon> 正在加载消息…
            </div>
            <div v-else-if="!messages.length" class="chat-empty">暂无消息</div>
            <template v-for="m in messages" :key="m.id">
              <div v-if="m.from === 'system'" class="chat-sys">{{ m.content }}</div>
              <div v-else class="chat-msg" :class="m.from">
                <div class="chat-meta">{{ msgMeta(m) }} · {{ formatDateTime(m.createdAt) }}</div>
                <div class="chat-bubble">{{ m.content }}</div>
              </div>
            </template>
          </div>

          <div class="chat-input">
            <el-input
              v-model="inputText"
              type="textarea"
              :rows="3"
              resize="none"
              :disabled="activeSession.status !== 'ACTIVE'"
              :placeholder="activeSession.status === 'ACTIVE' ? '输入回复内容，Enter 发送，Shift + Enter 换行' : '会话已结束，仅可查看历史消息'"
              @keydown="onKeydown"
              @compositionstart="enterSender.onCompositionStart"
              @compositionend="enterSender.onCompositionEnd"
            />
            <div class="chat-input-foot">
              <div class="quick-replies">
                <span class="quick-label">快捷回复：</span>
                <el-tag
                  v-for="q in quickReplies"
                  :key="q"
                  size="small"
                  effect="plain"
                  class="quick-tag"
                  @click="applyQuickReply(q)"
                >{{ q }}</el-tag>
              </div>
              <el-button
                type="primary"
                :disabled="activeSession.status !== 'ACTIVE' || !inputText.trim()"
                @click="sendMessage"
              >发送</el-button>
            </div>
          </div>
        </el-card>

        <el-card v-else shadow="never" class="chat-card">
          <div class="chat-placeholder">
            <el-icon class="placeholder-icon"><Service /></el-icon>
            <h3>等待客户转人工接入</h3>
            <p>当客户在 AI 智能客服中输入「转人工」等意图时，系统会通过 Netty 实时连接自动分配会话给您。</p>
            <p class="placeholder-tip">当前在线客服 {{ overview.onlineAgents }} 人 · 排队等待 {{ overview.waitingCount }} 人</p>
          </div>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup>
import { ref, reactive, computed, nextTick, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage, ElMessageBox, ElNotification } from 'element-plus'
import { Refresh, Loading, Service, ChatLineRound, UserFilled, ChatDotRound, CircleCheck, Bell } from '@element-plus/icons-vue'
import { markRaw } from 'vue'
import { humanApi } from '@/api/human'
import { createHumanWsClient } from '@/utils/humanWs'
import { createEnterSender } from '@/utils/keyboard'

const online = ref(true)
const wsConnected = ref(false)
const wsError = ref('')
const overview = reactive({
  agentName: '',
  onlineAgents: 0,
  waitingCount: 0,
  myActiveCount: 0,
  todayServed: 0,
  capacity: 10,
  online: false
})
const sessions = ref([])
const activeId = ref('')
const messages = ref([])
const inputText = ref('')
const messagesLoading = ref(false)
const msgRef = ref(null)
let ws = null

// ===== 新会话 / 新消息提醒（提示音 + 常驻弹窗 + 桌面通知 + 标签页标题闪烁 + 会话角标） =====
const soundEnabled = ref(localStorage.getItem('ai-cs-agent-sound') !== 'off')
const notifyPermission = ref(typeof Notification !== 'undefined' ? Notification.permission : 'denied')
const unreadMap = reactive({})
const notes = new Map()
let audioCtx = null
let titleTimer = null
let titleBase = ''
let flashText = ''

function ensureAudio() {
  try {
    if (!audioCtx) {
      const Ctx = window.AudioContext || window.webkitAudioContext
      if (!Ctx) return null
      audioCtx = new Ctx()
    }
    if (audioCtx.state === 'suspended') audioCtx.resume().catch(() => {})
    return audioCtx
  } catch (e) {
    return null
  }
}

function playTone(pattern) {
  if (!soundEnabled.value) return
  const ctx = ensureAudio()
  if (!ctx) return
  try {
    const now = ctx.currentTime + 0.02
    pattern.forEach(([freq, start, dur]) => {
      const osc = ctx.createOscillator()
      const gain = ctx.createGain()
      osc.type = 'sine'
      osc.frequency.value = freq
      gain.gain.setValueAtTime(0.0001, now + start)
      gain.gain.exponentialRampToValueAtTime(0.22, now + start + 0.02)
      gain.gain.exponentialRampToValueAtTime(0.0001, now + start + dur)
      osc.connect(gain)
      gain.connect(ctx.destination)
      osc.start(now + start)
      osc.stop(now + start + dur + 0.03)
    })
  } catch (e) {
    // 音频播放失败不影响提醒
  }
}
const NEW_SESSION_TONE = [[880, 0, 0.16], [1174.66, 0.18, 0.26]] // 新会话：叮-咚
const NEW_MESSAGE_TONE = [[987.77, 0, 0.12], [783.99, 0.13, 0.18]] // 新消息：两声短促

function onSoundToggle(val) {
  localStorage.setItem('ai-cs-agent-sound', val ? 'on' : 'off')
  if (val) {
    ensureAudio()
    playTone(NEW_MESSAGE_TONE)
  }
}

function requestDesktopNotify() {
  if (typeof Notification === 'undefined') {
    ElMessage.warning('当前浏览器不支持桌面通知')
    return
  }
  Notification.requestPermission()
    .then((p) => {
      notifyPermission.value = p
      if (p === 'granted') ElMessage.success('桌面通知已开启，页面在后台时也能收到新会话提醒')
      else if (p === 'denied') ElMessage.warning('桌面通知被浏览器禁止，可在地址栏左侧「网站设置」中允许通知')
    })
    .catch(() => {})
}

function isPageActive() {
  return !document.hidden && document.hasFocus()
}

function showDesktopNotification(title, body, sessionId) {
  if (typeof Notification === 'undefined' || Notification.permission !== 'granted') return
  if (isPageActive()) return
  try {
    const n = new Notification(title, { body, tag: `human-session-${sessionId}`, renotify: true })
    n.onclick = () => {
      try {
        window.focus()
      } catch (e) {
        // ignore
      }
      const s = sessions.value.find((x) => x.id === sessionId)
      if (s) selectSession(s)
      n.close()
    }
  } catch (e) {
    // 忽略桌面通知失败
  }
}

function startTitleFlash(text) {
  flashText = text
  if (!titleBase) titleBase = document.title || '人工客服工作台'
  if (titleTimer) return
  let on = false
  titleTimer = setInterval(() => {
    on = !on
    document.title = on ? `【${flashText}】${titleBase}` : titleBase
  }, 900)
}

function stopTitleFlash() {
  if (titleTimer) {
    clearInterval(titleTimer)
    titleTimer = null
  }
  if (titleBase) document.title = titleBase
}

function closeNote(sessionId) {
  const n = notes.get(sessionId)
  if (n) {
    try {
      n.close()
    } catch (e) {
      // ignore
    }
    notes.delete(sessionId)
  }
}

function notifySession(session, { title, message, type = 'success', sound = 'session' }) {
  const sid = session.id
  closeNote(sid)
  try {
    const inst = ElNotification({
      title,
      message,
      type,
      duration: 0,
      position: 'top-right',
      showClose: true,
      customClass: 'human-notify',
      onClick: () => {
        const s = sessions.value.find((x) => x.id === sid)
        if (s) selectSession(s)
        closeNote(sid)
      }
    })
    notes.set(sid, inst)
  } catch (e) {
    // ignore
  }
  playTone(sound === 'message' ? NEW_MESSAGE_TONE : NEW_SESSION_TONE)
  if (!isPageActive()) startTitleFlash(title)
  showDesktopNotification(title, String(message).replace(/\n/g, ' '), sid)
}

function onWindowActive() {
  if (!document.hidden && document.hasFocus()) stopTitleFlash()
}

const quickReplies = [
  '您好，我是人工客服，请问有什么可以帮您？',
  '请稍等，我马上为您核实。',
  '已为您处理完成，请查看。',
  '感谢您的咨询，还有其他可以帮您吗？'
]

const activeSession = computed(() => sessions.value.find((s) => s.id === activeId.value) || null)
const statCards = computed(() => [
  {
    key: 'pending',
    label: '待处理用户数',
    hint: '排队等待 + 我的进行中（当前尚未结束、需要人工客服处理的客户数）',
    value: overview.waitingCount + overview.myActiveCount,
    color: '#409eff',
    icon: markRaw(UserFilled)
  },
  { key: 'mine', label: '我的进行中', value: overview.myActiveCount, color: '#67c23a', icon: markRaw(ChatDotRound) },
  { key: 'served', label: '今日已服务', value: overview.todayServed, color: '#909399', icon: markRaw(CircleCheck) }
])

function formatDateTime(ts) {
  if (!ts) return '—'
  const d = new Date(Number(ts))
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function mapSession(s) {
  return {
    id: s.id,
    userId: s.userId,
    userName: s.userName || '',
    agentId: s.agentId ?? null,
    agentName: s.agentName || '',
    status: s.status || 'CLOSED',
    question: s.question || '',
    lastMessage: s.lastMessage || '',
    messageCount: s.messageCount ?? 0,
    endedBy: s.endedBy || '',
    createdAt: s.createdAt || null,
    acceptedAt: s.acceptedAt || null,
    closedAt: s.closedAt || null,
    updatedAt: s.updatedAt || s.createdAt || Date.now()
  }
}

function mapMsg(m) {
  return {
    id: m.id ?? `${Date.now()}-${Math.random()}`,
    sessionId: m.sessionId || '',
    from: m.from || 'system',
    senderId: m.senderId ?? null,
    senderName: m.senderName || '',
    content: m.content || '',
    aiHistory: !!m.aiHistory,
    createdAt: m.createdAt || m.time || Date.now()
  }
}

/** 消息发送者展示：客户 / AI 助手（接入前历史）/ 客服本人 */
function msgMeta(m) {
  if (m.from === 'user') return m.senderName || '客户'
  if (m.from === 'ai') return 'AI 助手（接入前历史）'
  if (m.from === 'agent') return '我'
  return m.senderName || ''
}

function sortSessions() {
  sessions.value.sort((a, b) => {
    const sa = a.status === 'ACTIVE' ? 0 : 1
    const sb = b.status === 'ACTIVE' ? 0 : 1
    if (sa !== sb) return sa - sb
    return (b.updatedAt || 0) - (a.updatedAt || 0)
  })
}

function upsertSession(s) {
  const list = sessions.value
  const idx = list.findIndex((x) => x.id === s.id)
  if (idx >= 0) {
    list[idx] = { ...list[idx], ...s }
  } else {
    list.unshift(s)
  }
  sortSessions()
}

function applyOverview(data) {
  if (!data) return
  if (data.agentName) overview.agentName = data.agentName
  if (data.onlineAgents != null) overview.onlineAgents = data.onlineAgents
  if (data.waitingCount != null) overview.waitingCount = data.waitingCount
  if (data.myActiveCount != null) overview.myActiveCount = data.myActiveCount
  if (data.todayServed != null) overview.todayServed = data.todayServed
  if (data.capacity != null) overview.capacity = data.capacity
  if (data.online != null) overview.online = data.online
}

function scrollBottom() {
  nextTick(() => {
    if (msgRef.value) {
      msgRef.value.scrollTop = msgRef.value.scrollHeight
    }
  })
}

async function loadOverview() {
  try {
    const res = await humanApi.overview()
    applyOverview(res?.data)
  } catch (e) {
    // 概览接口失败时保留现有数据（WS 统计仍会推送）
  }
}

async function loadSessions() {
  try {
    const res = await humanApi.sessions()
    const data = res?.data || {}
    sessions.value = (data.sessions || []).map(mapSession)
    applyOverview(data.overview)
    sortSessions()
    if (activeId.value && !sessions.value.some((s) => s.id === activeId.value)) {
      activeId.value = ''
      messages.value = []
    }
    if (!activeId.value) {
      const firstActive = sessions.value.find((s) => s.status === 'ACTIVE')
      if (firstActive) {
        selectSession(firstActive)
      }
    }
  } catch (e) {
    // 会话列表接口失败时保留现有状态
  }
}

async function refreshAll() {
  await Promise.all([loadOverview(), loadSessions()])
}

async function selectSession(s) {
  activeId.value = s.id
  if (unreadMap[s.id]) unreadMap[s.id] = 0
  closeNote(s.id)
  inputText.value = ''
  messagesLoading.value = true
  try {
    const res = await humanApi.sessionMessages(s.id)
    if (activeId.value !== s.id) return
    messages.value = (res?.data?.messages || []).map(mapMsg)
    if (res?.data?.session) upsertSession(mapSession(res.data.session))
  } catch (e) {
    if (activeId.value === s.id) messages.value = []
  } finally {
    messagesLoading.value = false
    scrollBottom()
  }
}

function applyQuickReply(q) {
  const s = activeSession.value
  if (!s || s.status !== 'ACTIVE') return
  inputText.value = q
}

function sendMessage() {
  const s = activeSession.value
  if (!s || s.status !== 'ACTIVE') return
  const text = inputText.value.trim()
  if (!text) return
  if (text.length > 2000) {
    ElMessage.warning('消息过长，请控制在 2000 字以内')
    return
  }
  if (!wsConnected.value) {
    ElMessage.warning('实时连接已断开，请等待重连后再发送')
    return
  }
  if (ws?.send({ type: 'message', sessionId: s.id, content: text })) {
    inputText.value = ''
  }
}

const enterSender = createEnterSender()

function onKeydown(e) {
  if (enterSender.shouldSend(e)) {
    e.preventDefault()
    sendMessage()
  }
}

async function endActiveSession() {
  const s = activeSession.value
  if (!s || s.status !== 'ACTIVE') return
  try {
    await ElMessageBox.confirm('确定结束与客户的本次人工服务吗？结束后客户可继续向 AI 智能客服提问。', '结束会话', {
      type: 'warning',
      confirmButtonText: '结束会话',
      cancelButtonText: '取消'
    })
  } catch (e) {
    return
  }
  if (wsConnected.value && ws?.send({ type: 'close_session', sessionId: s.id })) {
    return
  }
  try {
    await humanApi.closeSession(s.id)
    ElMessage.success('会话已结束')
    loadOverview()
    loadSessions()
  } catch (e) {
    // 错误已由请求拦截器提示
  }
}

function toggleOnline(val) {
  if (!wsConnected.value) {
    if (val) {
      wsError.value = '实时连接尚未就绪，正在重新连接…'
      ws?.connect()
    }
    return
  }
  if (val) {
    if (!ws.send({ type: 'agent_online' })) {
      ElMessage.warning('发送上线指令失败，请稍后重试')
    }
  } else {
    ws.send({ type: 'agent_offline' })
    ElMessage.info('已下线，不再接收新的转人工会话')
  }
}

function onWsEvent(ev) {
  if (!ev || !ev.type) return
  switch (ev.type) {
    case 'hello':
      if (ev.name) overview.agentName = ev.name
      overview.onlineAgents = ev.onlineAgents ?? overview.onlineAgents
      overview.waitingCount = ev.waitingCount ?? overview.waitingCount
      break
    case 'agent_state':
      online.value = !!ev.online
      overview.onlineAgents = ev.onlineAgents ?? overview.onlineAgents
      overview.waitingCount = ev.waitingCount ?? overview.waitingCount
      overview.capacity = ev.capacity ?? overview.capacity
      break
    case 'stats':
      overview.onlineAgents = ev.onlineAgents ?? overview.onlineAgents
      overview.waitingCount = ev.waitingCount ?? overview.waitingCount
      overview.myActiveCount = ev.myActiveCount ?? overview.myActiveCount
      overview.capacity = ev.capacity ?? overview.capacity
      break
    case 'session_assigned': {
      if (!ev.session) break
      const s = mapSession(ev.session)
      upsertSession(s)
      const msgs = (ev.messages || []).map(mapMsg)
      const curActive = sessions.value.find((x) => x.id === activeId.value && x.status === 'ACTIVE')
      const autoOpened = !curActive || !activeId.value || activeId.value === s.id
      if (autoOpened) {
        activeId.value = s.id
        messages.value = msgs
        unreadMap[s.id] = 0
        sortSessions()
        scrollBottom()
      } else {
        unreadMap[s.id] = (unreadMap[s.id] || 0) + 1
        sortSessions()
      }
      const who = s.userName || ('用户' + s.userId)
      const question = (s.question || '').trim()
      const tip = autoOpened ? '已自动切换到该会话' : '点击此提示或左侧「新」会话查看并回复'
      notifySession(s, {
        title: `${ev.transferred ? '会话转接' : '新客户接入'}：${who}`,
        message: `${question ? `客户咨询：${question.slice(0, 80)}\n` : '客户发起人工服务请求\n'}${tip}`,
        type: ev.transferred ? 'warning' : 'success',
        sound: 'session'
      })
      loadOverview()
      break
    }
    case 'message': {
      const sid = ev.sessionId
      const item = mapMsg(ev)
      const s = sessions.value.find((x) => x.id === sid)
      if (s) {
        s.lastMessage = ev.content || s.lastMessage
        s.updatedAt = ev.createdAt || Date.now()
        sortSessions()
      } else if (sid) {
        loadSessions()
      }
      if (sid === activeId.value) {
        if (!messages.value.some((m) => m.id === item.id)) {
          messages.value.push(item)
        }
        scrollBottom()
        // 客户新消息到达但页面不在前台时也提醒
        if (ev.from === 'user' && !isPageActive() && s) {
          notifySession(s, {
            title: `客户新消息：${s.userName || ('用户' + s.userId)}`,
            message: `${(ev.content || '').slice(0, 80)}\n点击查看会话`,
            type: 'info',
            sound: 'message'
          })
        }
      } else if (ev.from === 'user' && sid) {
        unreadMap[sid] = (unreadMap[sid] || 0) + 1
        if (s) {
          notifySession(s, {
            title: `客户新消息：${s.userName || ('用户' + s.userId)}`,
            message: `${(ev.content || '').slice(0, 80)}${unreadMap[sid] > 1 ? `（共 ${unreadMap[sid]} 条未读）` : ''}\n点击查看会话`,
            type: 'info',
            sound: 'message'
          })
        }
      }
      break
    }
    case 'session_closed': {
      const s = sessions.value.find((x) => x.id === ev.sessionId)
      if (s) {
        s.status = 'CLOSED'
        s.endedBy = ev.by || ''
        s.closedAt = ev.closedAt || Date.now()
        s.updatedAt = Date.now()
        sortSessions()
      }
      delete unreadMap[ev.sessionId]
      closeNote(ev.sessionId)
      if (ev.sessionId === activeId.value) {
        ElMessage.info(ev.reason || '会话已结束')
      }
      loadOverview()
      break
    }
    case 'user_offline': {
      if (ev.sessionId === activeId.value) {
        messages.value.push({
          id: `local-${Date.now()}`,
          sessionId: ev.sessionId,
          from: 'system',
          content: ev.message || `用户连接已断开，${ev.graceSeconds || 60} 秒内重连可恢复`,
          createdAt: Date.now()
        })
        scrollBottom()
      }
      break
    }
    case 'user_online': {
      if (ev.sessionId === activeId.value) {
        messages.value.push({
          id: `local-${Date.now()}`,
          sessionId: ev.sessionId,
          from: 'system',
          content: ev.message || '用户已重新连接',
          createdAt: Date.now()
        })
        scrollBottom()
      }
      break
    }
    case 'error':
      ElMessage.warning(ev.message || '操作失败')
      break
    default:
      break
  }
}

function initWs() {
  ws = createHumanWsClient({
    onEvent: onWsEvent,
    onStatus: (status, info) => {
      wsConnected.value = status === 'open'
      if (status === 'open') {
        wsError.value = ''
      } else if (status === 'error') {
        wsError.value = typeof info === 'string' ? info : '人工客服实时连接失败'
      }
    }
  })
  ws.setOpenHandler(() => {
    wsError.value = ''
    if (online.value) {
      ws.send({ type: 'agent_online' })
    }
    loadOverview()
    loadSessions()
  })
  ws.connect()
}

function reconnectWs() {
  wsError.value = ''
  ws?.connect()
}

function unlockAudio() {
  ensureAudio()
}

onMounted(async () => {
  titleBase = document.title || '人工客服工作台'
  // 浏览器要求用户交互后才能播放提示音：任意点击/按键时解锁音频上下文
  window.addEventListener('pointerdown', unlockAudio, { passive: true })
  window.addEventListener('keydown', unlockAudio, { passive: true })
  window.addEventListener('focus', onWindowActive)
  document.addEventListener('visibilitychange', onWindowActive)
  await refreshAll()
  initWs()
})

onBeforeUnmount(() => {
  if (ws) ws.close()
  window.removeEventListener('pointerdown', unlockAudio)
  window.removeEventListener('keydown', unlockAudio)
  window.removeEventListener('focus', onWindowActive)
  document.removeEventListener('visibilitychange', onWindowActive)
  if (titleTimer) {
    clearInterval(titleTimer)
    titleTimer = null
  }
  if (titleBase) document.title = titleBase
  notes.forEach((n) => {
    try {
      n.close()
    } catch (e) {
      // ignore
    }
  })
  notes.clear()
})
</script>

<style scoped>
.workbench { padding-bottom: 8px; }
.wb-header-card { margin-bottom: 12px; }
.wb-header { display: flex; align-items: center; justify-content: space-between; gap: 16px; flex-wrap: wrap; }
.wb-title { display: flex; align-items: center; gap: 8px; font-size: 16px; font-weight: 600; color: var(--app-text, #303133); }
.wb-title .el-icon { color: #409eff; font-size: 20px; }
.wb-sub { margin-top: 6px; font-size: 12px; color: #909399; }
.wb-header-right { display: flex; align-items: center; gap: 10px; }
.online-label { font-size: 13px; color: #606266; }
.wb-alert { margin-bottom: 12px; }
.wb-stats { margin-bottom: 12px; }
.stat-card { border-radius: 10px; }
.stat-item { display: flex; align-items: center; gap: 12px; }
.stat-icon { width: 42px; height: 42px; border-radius: 10px; display: flex; align-items: center; justify-content: center; color: #fff; font-size: 20px; }
.stat-value { font-size: 22px; font-weight: 600; line-height: 1.2; color: var(--app-text, #303133); }
.stat-label { font-size: 12px; color: #909399; margin-top: 2px; }
.wb-main { height: calc(100vh - 330px); min-height: 460px; }
.wb-col { height: 100%; }
.session-card, .chat-card { height: 100%; display: flex; flex-direction: column; }
.session-card :deep(.el-card__body), .chat-card :deep(.el-card__body) { flex: 1; min-height: 0; display: flex; flex-direction: column; padding: 0; }
.session-card :deep(.el-card__header), .chat-card :deep(.el-card__header) { padding: 12px 16px; flex-shrink: 0; }
.card-head { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }
.card-count { font-size: 12px; font-weight: 400; color: #909399; }
.session-list { flex: 1; overflow-y: auto; padding: 8px; }
.session-empty { display: flex; flex-direction: column; align-items: center; gap: 6px; color: #909399; font-size: 13px; padding: 48px 12px; text-align: center; }
.session-empty .el-icon { font-size: 32px; color: #c0c4cc; }
.session-empty p { margin: 0; }
.session-empty-tip { font-size: 12px; color: #b1b3b8; }
.session-item { display: flex; align-items: flex-start; gap: 10px; padding: 10px; border-radius: 8px; cursor: pointer; transition: background 0.15s; }
.session-item + .session-item { margin-top: 2px; }
.session-item:hover { background: #f5f7fa; }
.session-item.active { background: #ecf5ff; }
.session-item.has-unread { background: #fff1f0; box-shadow: inset 3px 0 0 #f56c6c; animation: unread-pulse 1.6s ease-in-out infinite; }
.session-item.has-unread:hover { background: #ffe7e5; }
.session-item.has-unread .session-name { color: #d93026; }
@keyframes unread-pulse {
  0%, 100% { box-shadow: inset 3px 0 0 #f56c6c, 0 0 0 0 rgba(245, 108, 108, 0.35); }
  50% { box-shadow: inset 3px 0 0 #f56c6c, 0 0 0 6px rgba(245, 108, 108, 0); }
}
.session-badge { flex-shrink: 0; }
.session-tags { display: inline-flex; align-items: center; gap: 4px; flex-shrink: 0; }
.session-avatar { background: #409eff; color: #fff; flex-shrink: 0; font-size: 14px; }
.session-meta { flex: 1; min-width: 0; }
.session-row { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.session-name { font-size: 13px; font-weight: 600; color: #303133; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.session-preview { font-size: 12px; color: #909399; margin-top: 3px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.session-time { font-size: 11px; color: #c0c4cc; margin-top: 3px; }
.chat-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.chat-head-left { display: flex; align-items: center; gap: 10px; min-width: 0; }
.chat-head-info { min-width: 0; }
.chat-user { display: flex; align-items: center; gap: 6px; font-size: 14px; font-weight: 600; color: #303133; }
.chat-question { font-size: 12px; color: #909399; margin-top: 2px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 420px; }
.chat-messages { flex: 1; overflow-y: auto; padding: 16px; background: #fafbfc; }
.chat-loading, .chat-empty { display: flex; align-items: center; justify-content: center; gap: 6px; color: #909399; font-size: 13px; padding: 30px 0; }
.chat-sys { text-align: center; font-size: 12px; color: #909399; background: #f0f2f5; border-radius: 10px; padding: 4px 10px; margin: 8px auto; width: fit-content; max-width: 88%; }
.chat-msg { display: flex; flex-direction: column; align-items: flex-start; margin-bottom: 14px; }
.chat-msg.agent { align-items: flex-end; }
.chat-meta { font-size: 11px; color: #a8abb2; margin-bottom: 3px; }
.chat-bubble { max-width: 78%; padding: 9px 12px; border-radius: 8px; font-size: 14px; line-height: 1.65; white-space: pre-wrap; word-break: break-word; box-shadow: 0 1px 3px rgba(0, 0, 0, 0.04); }
.chat-msg.user .chat-bubble { background: #fff; color: #303133; border: 1px solid #ebeef5; }
.chat-msg.agent .chat-bubble { background: #409eff; color: #fff; }
.chat-msg.ai .chat-bubble { background: #f4f4f5; color: #606266; border: 1px dashed #dcdfe6; }
.chat-input { border-top: 1px solid #ebeef5; padding: 12px 16px; background: #fff; flex-shrink: 0; }
.chat-input-foot { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; margin-top: 8px; }
.quick-replies { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; flex: 1; min-width: 0; }
.quick-label { font-size: 12px; color: #909399; }
.quick-tag { cursor: pointer; }
.quick-tag:hover { color: #409eff; border-color: #409eff; }
.chat-placeholder { flex: 1; display: flex; flex-direction: column; align-items: center; justify-content: center; color: #909399; text-align: center; padding: 30px; }
.placeholder-icon { font-size: 48px; color: #c0c4cc; margin-bottom: 12px; }
.chat-placeholder h3 { margin: 0 0 8px; color: var(--app-text, #303133); font-size: 16px; }
.chat-placeholder p { margin: 0 0 6px; font-size: 13px; max-width: 420px; line-height: 1.7; }
.placeholder-tip { color: #b1b3b8; font-size: 12px; }
</style>

<!-- 新会话 / 新消息提醒弹窗：teleport 到 body，不加 scoped -->
<style>
.human-notify { width: 340px !important; cursor: pointer; border-left: 4px solid #67c23a; box-shadow: 0 6px 20px rgba(0, 0, 0, 0.16) !important; }
.human-notify .el-notification__title { font-weight: 600; }
.human-notify .el-notification__content { margin-top: 4px; white-space: pre-line; line-height: 1.65; color: #606266; }
</style>

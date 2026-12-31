<template>
  <div class="chat-page">
    <el-row :gutter="16" class="chat-row">
      <!-- 左侧会话列表 -->
      <el-col :span="6" class="side-col">
        <el-card shadow="never" class="session-panel">
          <template #header>
            <div class="panel-header">
              <span>历史会话</span>
              <el-button type="primary" size="small" :icon="Plus" @click="newChat">新建</el-button>
            </div>
          </template>
          <div class="session-scroll">
            <div v-if="!sessions.length" class="session-empty">暂无历史会话</div>
            <div
              v-for="s in sessions"
              :key="s.id"
              class="session-item"
              :class="{ active: s.id === currentSession }"
              @click="switchSession(s.id)"
            >
              <div class="session-icon"><el-icon><ChatLineRound /></el-icon></div>
              <div class="session-meta">
                <div class="session-title">{{ s.title }}</div>
                <div class="session-time">{{ s.time }}</div>
              </div>
              <el-icon class="session-del" @click.stop="deleteSession(s.id)"><Delete /></el-icon>
            </div>
          </div>
        </el-card>
      </el-col>

      <!-- 右侧对话区 -->
      <el-col :span="18" class="chat-col">
        <el-card shadow="never" class="chat-panel">
          <template #header>
            <div class="panel-header">
              <div class="chat-title">
                <el-icon><Robot /></el-icon>
                <span>AI 智能客服助手</span>
                <el-tag size="small" :type="humanActive ? 'warning' : (chatInfo.ready === false ? 'danger' : 'success')" effect="light">
                  {{ humanActive ? 'AI 已暂停' : (chatInfo.ready === false ? '未就绪' : '在线') }}
                </el-tag>
                <el-tag v-if="chatInfo.model && !humanActive" size="small" type="info" effect="plain">{{ chatInfo.model }}</el-tag>
              </div>
              <div class="chat-actions">
                <el-tag v-if="showHumanStatusTag" size="small" :type="humanTagType" effect="light">
                  {{ humanHeaderText }}
                </el-tag>
                <el-button v-else size="small" type="success" plain :icon="Service" @click="transferToHuman">转人工</el-button>
                <el-tooltip content="清空当前对话"><el-button size="small" :icon="Delete" @click="clearChat" /></el-tooltip>
              </div>
            </div>
          </template>

          <el-alert
            v-if="chatInfo.ready === false"
            class="offline-alert"
            type="warning"
            :closable="false"
            show-icon
            :title="`对话模型未就绪：${chatInfo.error || '请检查 vLLM 对话服务（8000）是否已启动'}`"
          />

          <!-- 消息列表 -->
          <div class="message-wrap">
            <div class="message-list" ref="messageListRef" :class="{ 'is-empty': messages.length === 0 && !showHumanInline && !detailLoading }" @scroll.passive="onMessageScroll">
            <div v-if="detailLoading" class="detail-loading">
              <el-icon class="is-loading"><Loading /></el-icon>
              正在加载会话记录…
            </div>
            <div v-else-if="messages.length === 0 && !showHumanInline" class="empty-chat">
              <el-icon class="empty-icon"><Robot /></el-icon>
              <h3>您好，我是 AI 智能客服助手</h3>
              <p>有什么可以帮您的吗？我会优先依据公司知识库为您解答。</p>
              <div v-if="!isHumanBusy" class="quick-questions">
                <el-button v-for="q in quickQuestions" :key="q" size="small" round @click="sendMessage(q)">{{ q }}</el-button>
              </div>
            </div>

            <div v-for="msg in messages" :key="msg.id" class="message" :class="msg.role">
              <el-avatar :size="34" class="msg-avatar" :style="{ background: msg.role === 'user' ? '#409eff' : '#67c23a' }">
                <el-icon><component :is="msg.role === 'user' ? 'User' : 'Robot'" /></el-icon>
              </el-avatar>
              <div class="msg-body">
                <div class="msg-name">
                  {{ msg.role === 'user' ? '我' : 'AI 助手' }}
                  <el-tag v-if="msg.role === 'assistant' && msg.model" size="small" type="info" effect="plain" class="msg-model">{{ msg.model }}</el-tag>
                </div>

                <!-- 等待首字：打字动画 -->
                <div v-if="msg.pending && !msg.content" class="msg-content">
                  <div class="typing"><span></span><span></span><span></span></div>
                  <div v-if="msg.statusText" class="msg-status">{{ msg.statusText }}</div>
                </div>
                <div v-else class="msg-content" :class="{ 'is-error': msg.error }">
                  <div class="msg-text" v-html="renderText(msg.content)"></div>
                  <div v-if="msg.pending && msg.statusText" class="msg-status">{{ msg.statusText }}</div>
                  <div v-if="msg.error" class="msg-retry">
                    <el-button link type="primary" size="small" @click="retryMessage(msg)">重新回答</el-button>
                  </div>
                </div>

                <!-- 知识库引用来源：整体折叠，展开后可点击单条查看完整信息 -->
                <div v-if="msg.references && msg.references.length" class="msg-refs">
                  <div class="refs-head" @click="toggleRefs(msg)">
                    <el-icon class="refs-arrow"><component :is="msg.refsOpen ? ArrowDown : ArrowRight" /></el-icon>
                    <el-icon><Collection /></el-icon>
                    <span class="refs-title">参考知识</span>
                    <span class="refs-count">{{ msg.references.length }}</span>
                    <span v-if="msg.clearance" class="refs-clearance">可访问密级 {{ msg.clearance }}</span>
                    <span class="refs-toggle">{{ msg.refsOpen ? '收起' : '展开查看' }}</span>
                  </div>
                  <div v-show="msg.refsOpen" class="refs-body">
                    <div
                      v-for="r in msg.references"
                      :key="r.index"
                      class="ref-item"
                      @click="openReference(msg, r)"
                    >
                      <div class="ref-head">
                        <span class="ref-no">[{{ r.index }}]</span>
                        <span class="ref-title">{{ r.title }}</span>
                        <el-tag size="small" effect="plain">{{ r.category }}</el-tag>
                        <el-tag size="small" type="info" effect="plain">{{ r.level }} {{ r.levelLabel }}</el-tag>
                        <span class="ref-score">相似度 {{ Number(r.score || 0).toFixed(3) }}</span>
                      </div>
                      <div class="ref-excerpt">{{ r.excerpt }}</div>
                      <div class="ref-more">
                        点击查看完整内容与元信息
                        <el-icon><ArrowRight /></el-icon>
                      </div>
                    </div>
                  </div>
                </div>

                <div class="msg-time">
                  {{ msg.time }}
                  <template v-if="msg.role === 'assistant' && msg.latencyMs"> · 耗时 {{ (msg.latencyMs / 1000).toFixed(1) }}s</template>
                  <template v-if="msg.role === 'assistant' && msg.synced === false"> · 未保存到会话记录</template>
                </div>
              </div>
            </div>

            <!-- 人工客服会话直接在当前会话中继续（不再弹小窗），排在 AI 对话历史之后 -->
            <template v-if="showHumanInline">
              <div class="human-divider">
                <span>人工客服会话{{ human.status === 'active' && human.agentName ? ` · ${human.agentName}` : '' }}</span>
              </div>
              <template v-for="hm in humanDisplayMessages" :key="'h-' + hm.id">
                <div v-if="hm.from === 'system'" class="human-sys-inline">{{ hm.content }}</div>
                <div v-else class="message" :class="hm.from === 'user' ? 'user' : 'agent'">
                  <el-avatar :size="34" class="msg-avatar" :style="{ background: hm.from === 'user' ? '#409eff' : '#67c23a' }">
                    <el-icon><component :is="hm.from === 'user' ? 'User' : 'Service'" /></el-icon>
                  </el-avatar>
                  <div class="msg-body">
                    <div class="msg-name">
                      {{ hm.from === 'user' ? '我' : (hm.senderName || '人工客服') }}
                      <el-tag size="small" type="success" effect="plain" class="msg-model">人工客服</el-tag>
                    </div>
                    <div class="msg-content human-msg-content" :class="{ 'is-agent': hm.from !== 'user' }">{{ hm.content }}</div>
                    <div class="msg-time">{{ formatTime(hm.createdAt) }}</div>
                  </div>
                </div>
              </template>
            </template>
            </div>

            <transition name="scroll-btn">
              <el-button
                v-if="!stickBottom"
                class="scroll-bottom-btn"
                size="small"
                round
                type="primary"
                plain
                :icon="ArrowDown"
                @click="jumpToBottom"
              >{{ hasNewBelow ? '有新消息，回到底部' : '回到底部' }}</el-button>
            </transition>
          </div>

          <!-- 输入区：人工客服接入后在当前会话内直接对话（不再弹小窗），AI 暂停；结束人工服务后自动恢复 AI -->
          <div class="input-area" :class="{ 'is-human': isHumanBusy }">
            <template v-if="human.status === 'active'">
              <div class="human-active-bar">
                <div class="takeover-info">
                  <el-icon class="takeover-icon"><Service /></el-icon>
                  <div class="takeover-text">
                    <div class="takeover-title">人工客服「{{ human.agentName || '人工客服' }}」已接入，AI 助手已关闭</div>
                    <div class="takeover-desc">直接在这里输入消息与人工客服沟通，结束人工服务后将自动恢复 AI 对话。</div>
                  </div>
                </div>
                <el-button size="small" type="danger" plain @click="endHumanSession">结束人工服务</el-button>
              </div>
              <el-input
                v-model="human.input"
                type="textarea"
                :rows="3"
                resize="none"
                placeholder="请输入要发送给人工客服的消息，Enter 发送，Shift + Enter 换行"
                @keydown="onHumanKeydown"
                @compositionstart="humanEnter.onCompositionStart"
                @compositionend="humanEnter.onCompositionEnd"
              />
              <div class="input-footer">
                <div class="input-options">
                  <span class="input-tip">人工客服在线服务中 · 由真实客服回复</span>
                </div>
                <div class="input-buttons">
                  <el-button type="primary" :disabled="!human.input.trim()" @click="sendHumanMessage()">
                    发送<el-icon class="send-icon"><Promotion /></el-icon>
                  </el-button>
                </div>
              </div>
            </template>
            <div v-else-if="human.status === 'connecting' || human.status === 'waiting'" class="human-waiting-box">
              <el-icon class="is-loading waiting-icon"><Loading /></el-icon>
              <div class="takeover-text">
                <div class="takeover-title">
                  {{ human.status === 'connecting' ? '正在连接人工客服…' : `正在等待人工客服接入${human.queuePosition ? `（排队第 ${human.queuePosition} 位）` : ''}` }}
                </div>
                <div class="takeover-desc">{{ humanQueueTip }}</div>
              </div>
              <el-button size="small" plain @click="cancelHumanTransfer">取消排队</el-button>
            </div>
            <template v-else>
              <el-alert
                v-if="human.status === 'ended' && showHumanInline"
                class="ended-alert"
                :type="human.error ? 'error' : 'info'"
                :closable="false"
                show-icon
                :title="human.error || human.endedReason || '本次人工服务已结束，可继续向 AI 助手提问'"
              />
              <el-input
                v-model="inputText"
                type="textarea"
                :rows="3"
                resize="none"
                placeholder="请输入您的问题，Enter 发送，Shift + Enter 换行"
                @keydown="handleKeydown"
                @compositionstart="chatEnter.onCompositionStart"
                @compositionend="chatEnter.onCompositionEnd"
              />
              <div class="input-footer">
                <div class="input-options">
                  <el-switch v-model="useRag" size="small" :disabled="thinking" />
                  <span class="rag-label">知识库检索</span>
                  <span class="input-tip">
                    {{ useRag ? '优先依据公司知识库作答并标注引用' : '未启用知识库，仅基于模型通用知识回答' }} · 回答由 AI 生成，仅供参考
                  </span>
                </div>
                <div class="input-buttons">
                  <el-button :disabled="thinking" @click="transferToHuman">转人工</el-button>
                  <el-button type="primary" :loading="thinking" :disabled="!inputText.trim() || thinking" @click="sendMessage()">
                    发送<el-icon class="send-icon"><Promotion /></el-icon>
                  </el-button>
                </div>
              </div>
            </template>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 参考知识详情弹窗：完整切块内容 + 全部元信息 -->
    <el-dialog
      v-model="refDialog.visible"
      width="760px"
      top="6vh"
      class="ref-detail-dialog"
      append-to-body
      destroy-on-close
    >
      <template #header>
        <div class="ref-dialog-head">
          <span class="ref-dialog-no">[{{ refDialog.index }}]</span>
          <span class="ref-dialog-name">{{ refDialog.ref?.title || '参考知识详情' }}</span>
        </div>
      </template>

      <div v-if="refDialog.ref" class="ref-dialog-body">
        <div class="ref-dialog-tags">
          <el-tag size="small" effect="plain">{{ refDialog.ref.category || '未分类' }}</el-tag>
          <el-tag size="small" type="info" effect="plain">{{ refDialog.ref.level }} {{ refDialog.ref.levelLabel }}</el-tag>
          <el-tag size="small" type="success" effect="plain">相似度 {{ Number(refDialog.ref.score || 0).toFixed(3) }}</el-tag>
          <el-tag v-if="refDialog.ref.fileType" size="small" effect="plain">{{ refDialog.ref.fileType }}</el-tag>
          <el-tag v-if="refDialog.ref.chunkIndex !== undefined" size="small" type="warning" effect="plain">
            第 {{ Number(refDialog.ref.chunkIndex) + 1 }} 块
          </el-tag>
        </div>

        <el-alert
          v-if="refDialog.error"
          type="error"
          :closable="false"
          show-icon
          :title="`加载参考知识详情失败：${refDialog.error}`"
          class="ref-dialog-alert"
        >
          <el-button size="small" type="primary" plain @click="fetchRefDetail">重新加载</el-button>
        </el-alert>

        <div v-else-if="refDialog.loading" class="ref-dialog-loading">
          <el-icon class="is-loading"><Loading /></el-icon>
          正在加载完整内容…
        </div>

        <template v-else-if="refDialog.data">
          <el-alert
            v-if="refDialog.fallbackNote"
            type="info"
            :closable="false"
            show-icon
            :title="refDialog.fallbackNote"
            class="ref-dialog-alert"
          />

          <div class="ref-section-title">
            <span>完整内容</span>
            <span class="ref-char-count">{{ refDialog.data.contentLength ?? (refDialog.data.content || '').length }} 字</span>
          </div>
          <div class="ref-full-content">{{ refDialog.data.content || '（该切片暂无文本内容）' }}</div>

          <div class="ref-section-title">元信息</div>
          <el-descriptions :column="2" border size="small" class="ref-desc">
            <el-descriptions-item label="知识标题" :span="2">{{ refDialog.data.title || '—' }}</el-descriptions-item>
            <el-descriptions-item label="所属类型">{{ refDialog.data.category || '—' }}</el-descriptions-item>
            <el-descriptions-item label="资料密级">
              {{ refDialog.data.level }} {{ refDialog.data.levelLabel }}
            </el-descriptions-item>
            <el-descriptions-item label="来源文件类型">{{ refDialog.data.fileType || '—' }}</el-descriptions-item>
            <el-descriptions-item label="所在切片">
              第 {{ Number(refDialog.data.chunkIndex || 0) + 1 }} 块（序号 {{ refDialog.data.chunkIndex }}）
            </el-descriptions-item>
            <el-descriptions-item label="切块字符区间">
              {{ refDialog.data.start != null && refDialog.data.end != null ? `${refDialog.data.start} ~ ${refDialog.data.end}` : '—' }}
            </el-descriptions-item>
            <el-descriptions-item label="切块长度">
              {{ refDialog.data.length != null ? `${refDialog.data.length} 字` : '—' }}
            </el-descriptions-item>
            <el-descriptions-item label="切块策略">{{ refDialog.data.strategy || '—' }}</el-descriptions-item>
            <el-descriptions-item label="切块参数">
              {{ refDialog.data.chunkSize != null ? `${refDialog.data.chunkSize} 字 / 重叠 ${refDialog.data.chunkOverlap ?? 0} 字` : '—' }}
            </el-descriptions-item>
            <el-descriptions-item label="向量模型">
              {{ refDialog.data.model ? `${refDialog.data.model}（${refDialog.data.dimension} 维）` : '—' }}
            </el-descriptions-item>
            <el-descriptions-item label="入库时间">{{ formatTs(refDialog.data.createdAt) }}</el-descriptions-item>
            <el-descriptions-item label="切块 ID" :span="2">
              <span class="ref-mono">{{ refDialog.data.chunkId || '—' }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="所属文档 ID" :span="2">
              <span class="ref-mono">{{ refDialog.data.archiveId || '—' }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="备注" :span="2">{{ refDialog.data.remark || '—' }}</el-descriptions-item>
          </el-descriptions>
        </template>
      </div>

      <template #footer>
        <el-button v-if="refDialog.data?.content" @click="copyRefContent">复制完整内容</el-button>
        <el-button type="primary" @click="refDialog.visible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, nextTick, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus, Delete, Promotion, Collection, ArrowRight, ArrowDown, Loading, Service } from '@element-plus/icons-vue'
import { getToken, getUser, clearAuth } from '@/utils/auth'
import { aiApi } from '@/api/ai'
import { humanApi } from '@/api/human'
import { createHumanWsClient } from '@/utils/humanWs'
import { createEnterSender } from '@/utils/keyboard'
import router from '@/router'

const STORE_PREFIX = 'ai-cs-chat-v1:'
const MAX_SESSIONS = 20
const MAX_MESSAGES = 80
const MAX_HISTORY = 12
const TMP_PREFIX = 'tmp-'
// 服务端生成的会话 ID：cs + 32 位 hex（ChatMemoryStore.newConversationId）
const PERSISTED_ID_RE = /^cs[0-9a-f]{32}$/

function isPersistedId(id) {
  return typeof id === 'string' && PERSISTED_ID_RE.test(id)
}

const quickQuestions = [
  '公司有哪些规章制度？',
  '年假政策是怎样的？',
  '差旅报销标准是多少？',
  '合同审批流程是什么？'
]

const sessions = ref([])
const currentSession = ref(null)
const detailLoading = ref(false)
const inputText = ref('')
const thinking = ref(false)
const useRag = ref(true)
const messageListRef = ref(null)
const chatInfo = reactive({ model: '', ready: null, error: '' })
const refDialog = reactive({
  visible: false,
  index: 0,
  loading: false,
  error: '',
  fallbackNote: '',
  ref: null,
  data: null
})

// ===== 人工客服（Netty WebSocket，在当前会话内直接对话） =====
const human = reactive({
  status: 'idle', // idle | connecting | waiting | active | ended
  sessionId: '',
  conversationId: '',
  agentName: '',
  messages: [],
  input: '',
  queuePosition: 0,
  queueTip: '',
  onlineAgents: 0,
  error: '',
  endedReason: '',
  wsState: '',
  pendingQuestion: '',
  pendingConversationId: '',
  lastQuestion: ''
})
let humanWs = null

const current = computed(() => sessions.value.find((s) => s.id === currentSession.value) || null)
const messages = computed(() => current.value?.messages || [])
const storeKey = computed(() => {
  const u = getUser()
  return STORE_PREFIX + (u?.userId || u?.id || 'guest')
})

const HUMAN_BUSY_STATUS = ['connecting', 'waiting', 'active']

const humanTagType = computed(() => {
  if (human.status === 'active') return 'success'
  if (human.status === 'waiting' || human.status === 'connecting') return 'warning'
  return 'info'
})
// 人工客服连接/排队/服务中：AI 暂停，输入区切换为人工客服输入（不再弹小窗）
const isHumanBusy = computed(() => HUMAN_BUSY_STATUS.includes(human.status))
const humanActive = computed(() => human.status === 'active')
// 人工消息是否属于当前会话（发起转人工的那条 AI 会话）
const humanBelongsToCurrent = computed(() => {
  if (human.status === 'idle') return false
  if (!human.conversationId) return true
  return current.value?.id === human.conversationId
})
const showHumanInline = computed(() => human.status !== 'idle' && humanBelongsToCurrent.value)
const showHumanStatusTag = computed(() => showHumanInline.value)
const humanHeaderText = computed(() => {
  if (human.status === 'active') return `人工客服：${human.agentName || '已接入'}`
  if (human.status === 'waiting') return human.queuePosition ? `人工客服排队中 · 第${human.queuePosition}位` : '人工客服排队中'
  if (human.status === 'connecting') return '正在连接人工客服…'
  if (human.status === 'ended') return '人工服务已结束'
  return ''
})
function normalizeHumanQuestion(s) {
  return String(s || '').replace(/[（(]转人工[)）]\s*$/, '').trim()
}
// 内联展示的人工消息：首条客户消息若与 AI 会话里已有的提问重复（同一句转人工提问），不再重复展示
const humanDisplayMessages = computed(() => {
  const list = human.messages || []
  const aiUsers = new Set(
    (current.value?.messages || [])
      .filter((m) => m.role === 'user')
      .slice(-10)
      .map((m) => normalizeHumanQuestion(m.content))
  )
  const out = []
  let firstUserChecked = false
  for (const m of list) {
    if (!firstUserChecked && m.from === 'user') {
      firstUserChecked = true
      if (aiUsers.has(normalizeHumanQuestion(m.content))) continue
    }
    out.push(m)
  }
  return out
})
/** 人工客服服务/转接中拦截所有发往 AI 的操作 */
function guardHumanActive() {
  if (!isHumanBusy.value) return false
  ElMessage.warning(humanActive.value
    ? '人工客服正在为您服务，AI 助手已关闭，请直接在当前会话中与人工客服沟通'
    : '正在为您转接人工客服，请稍候')
  return true
}
const humanQueueTip = computed(() => {
  if (human.queueTip) return human.queueTip
  return human.onlineAgents > 0
    ? '当前人工客服繁忙，正在为您排队，请稍候…'
    : '当前暂无在线人工客服，已为您排队，客服上线后将自动接入'
})

function formatTime(ts) {
  const d = new Date(ts || Date.now())
  const now = new Date()
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  if (d.toDateString() === now.toDateString()) return hm
  return `${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} ${hm}`
}

// ===== 消息列表自动滚动：始终贴底，用户上翻查看历史时不打扰 =====
const stickBottom = ref(true)
const hasNewBelow = ref(false)
const STICK_THRESHOLD = 80

function isNearBottom(el) {
  return el.scrollHeight - el.scrollTop - el.clientHeight <= STICK_THRESHOLD
}

function onMessageScroll() {
  const el = messageListRef.value
  if (!el) return
  const near = isNearBottom(el)
  stickBottom.value = near
  if (near) hasNewBelow.value = false
}

/**
 * 滚动到最新消息。
 * @param {boolean} force true=强制回到底部并恢复贴底（发送消息、切换会话、加载完成时）；
 *                        false=仅当用户本来就在底部附近时才跟随（流式输出、新消息到达时）
 */
function scrollToBottom(force = false) {
  if (force) {
    stickBottom.value = true
    hasNewBelow.value = false
  }
  nextTick(() => {
    const el = messageListRef.value
    if (!el) return
    if (!force && !stickBottom.value) {
      if (el.scrollHeight - el.scrollTop - el.clientHeight > STICK_THRESHOLD) {
        hasNewBelow.value = true
      }
      return
    }
    // 空会话（引导页）不需要滚动
    if (messages.value.length === 0 && !showHumanInline.value) {
      el.scrollTop = 0
      return
    }
    el.scrollTop = el.scrollHeight
    // 回答渲染（代码块、引用展开等）可能异步撑高内容，下一帧再校正一次
    requestAnimationFrame(() => {
      const cur = messageListRef.value
      if (cur && stickBottom.value) cur.scrollTop = cur.scrollHeight
    })
  })
}

function jumpToBottom() {
  const el = messageListRef.value
  stickBottom.value = true
  hasNewBelow.value = false
  if (el) {
    el.scrollTop = el.scrollHeight
    requestAnimationFrame(() => {
      if (messageListRef.value) messageListRef.value.scrollTop = messageListRef.value.scrollHeight
    })
  }
}

function saveStore() {
  try {
    const slim = sessions.value.slice(0, MAX_SESSIONS).map((s) => ({
      id: s.id,
      title: s.title,
      time: s.time,
      createdAt: s.createdAt,
      updatedAt: s.updatedAt,
      messageCount: s.messageCount,
      loaded: !!s.loaded,
      messages: (s.messages || []).slice(-MAX_MESSAGES).map((m) => ({
        ...m,
        pending: false,
        statusText: '',
        // 引用完整内容按 chunkId 点击时从后端拉取，本地只存元信息与摘要，避免占满 localStorage
        references: (m.references || []).map((r) => {
          if (!r || !r.chunkId) return r
          const { content, ...rest } = r
          return rest
        })
      }))
    }))
    localStorage.setItem(storeKey.value, JSON.stringify(slim))
  } catch (e) {
    // 本地存储写满时忽略，不影响当前会话
  }
}

/** 服务端消息 → 前端消息结构 */
function mapMessage(m) {
  return {
    id: m.id ?? Date.now() + Math.random(),
    role: m.role,
    content: m.content || '',
    time: formatTime(m.createdAt),
    createdAt: m.createdAt || null,
    error: !!m.error,
    model: m.model || '',
    clearance: m.clearance || '',
    latencyMs: m.latencyMs ?? null,
    references: Array.isArray(m.references) ? m.references : [],
    refsOpen: false,
    pending: false,
    statusText: ''
  }
}

/** 服务端会话摘要 → 前端会话结构 */
function mapSession(s) {
  return {
    id: s.id,
    title: s.title || '新对话',
    time: formatTime(s.updatedAt || s.createdAt),
    createdAt: s.createdAt || Date.now(),
    updatedAt: s.updatedAt || Date.now(),
    messageCount: s.messageCount ?? 0,
    messages: [],
    loaded: false
  }
}

/** 本地临时会话（尚未在服务端创建 / 会话服务不可用时的占位） */
function createLocalSession(select = true) {
  const now = Date.now()
  const s = {
    id: TMP_PREFIX + now + Math.floor(Math.random() * 1000),
    title: '新对话',
    time: '刚刚',
    createdAt: now,
    updatedAt: now,
    messageCount: 0,
    messages: [],
    loaded: true
  }
  sessions.value.unshift(s)
  if (select) currentSession.value = s.id
  saveStore()
  return s
}

function loadStore() {
  try {
    const raw = localStorage.getItem(storeKey.value)
    const list = raw ? JSON.parse(raw) : []
    sessions.value = Array.isArray(list)
      ? list.map((s) => ({
          ...mapSession(s),
          time: s.time || formatTime(s.updatedAt || s.createdAt),
          messages: Array.isArray(s.messages)
            ? s.messages.map((m) => ({ ...m, pending: false, statusText: '' }))
            : [],
          loaded: s.loaded !== false
        }))
      : []
  } catch (e) {
    sessions.value = []
  }
  if (sessions.value.length) {
    currentSession.value = sessions.value[0].id
  } else {
    createLocalSession(true)
  }
}

/** 从服务端同步会话列表（以服务端为准，合并本地已加载的消息；失败时保留本地缓存） */
async function syncSessions() {
  let serverList
  try {
    const res = await aiApi.sessions()
    serverList = Array.isArray(res?.data?.sessions) ? res.data.sessions : []
  } catch (e) {
    return // 会话服务不可用：保留本地缓存继续使用
  }
  const localById = new Map(sessions.value.filter((s) => isPersistedId(s.id)).map((s) => [s.id, s]))
  // 本地临时会话：只保留确有内容（旧版本地会话 / 断网期间发出问答）的，空占位“新对话”丢弃
  const localOnly = sessions.value.filter(
    (s) => !isPersistedId(s.id) && ((s.messages && s.messages.length > 0) || s.pending)
  )
  const serverSessions = serverList.map((raw) => {
    const s = mapSession(raw)
    const local = localById.get(raw.id)
    if (local && local.loaded && Array.isArray(local.messages)) {
      s.messages = local.messages
      s.loaded = true
    }
    return s
  })
  sessions.value = [...localOnly, ...serverSessions]
  if (!sessions.value.length) {
    createLocalSession(true)
    return
  }
  let cur = sessions.value.find((s) => s.id === currentSession.value)
  if (!cur) {
    cur = sessions.value[0]
    currentSession.value = cur.id
  }
  saveStore()
  if (isPersistedId(cur.id) && !cur.loaded) {
    await loadSessionMessages(cur.id)
  }
  scrollToBottom(true)
}

/** 加载某个服务端会话的最近消息 */
async function loadSessionMessages(id) {
  const s = sessions.value.find((x) => x.id === id)
  if (!s || !isPersistedId(id)) return
  if (thinking.value && currentSession.value === id) return // 正在回答时不用服务端数据覆盖本地流式内容
  detailLoading.value = true
  try {
    const res = await aiApi.session(id)
    const d = res?.data
    if (!d) return
    const msgs = (d.messages || []).map(mapMessage)
    // 加载期间用户可能已在该会话发出新提问：此时不覆盖本地消息
    const hasPending = (s.messages || []).some((m) => m.pending)
    if (!hasPending) {
      s.messages = msgs
      s.loaded = true
    }
    s.title = d.title || s.title
    s.messageCount = d.messageCount ?? msgs.length
    s.updatedAt = d.updatedAt || s.updatedAt
    s.time = formatTime(s.updatedAt)
    saveStore()
    if (currentSession.value === id) scrollToBottom(true)
  } catch (e) {
    // 会话可能已在其他端被删除：从列表移除
    if (String(e?.message || '').includes('不存在')) {
      removeSessionLocal(id)
    }
  } finally {
    detailLoading.value = false
  }
}

function bindConversationId(session, newId) {
  if (!newId || !isPersistedId(newId) || session.id === newId) return
  const oldId = session.id
  session.id = newId
  if (currentSession.value === oldId) currentSession.value = newId
}

function removeSessionLocal(id) {
  sessions.value = sessions.value.filter((s) => s.id !== id)
  if (currentSession.value === id) {
    if (sessions.value.length) {
      const next = sessions.value[0]
      currentSession.value = next.id
      if (isPersistedId(next.id) && !next.loaded) loadSessionMessages(next.id)
      scrollToBottom(true)
    } else {
      createLocalSession(true)
    }
  }
  saveStore()
}

async function loadChatInfo() {
  try {
    const res = await aiApi.chatInfo()
    const d = res.data || {}
    chatInfo.model = d.model || ''
    chatInfo.ready = d.ready !== false
    chatInfo.error = d.error || ''
  } catch (e) {
    chatInfo.ready = false
    chatInfo.error = e?.message || '对话服务状态获取失败'
  }
}

/** 纯文本转安全的轻量富文本（先转义，避免 XSS） */
function escapeHtml(s) {
  return String(s || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
}

function renderText(text) {
  let s = escapeHtml(text)
  s = s.replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
  s = s.replace(/`([^`]+)`/g, '<code>$1</code>')
  const out = []
  for (const raw of s.split('\n')) {
    const line = raw.trim()
    if (!line) {
      out.push('<div class="md-gap"></div>')
    } else if (/^#{1,4}\s+/.test(line)) {
      out.push(`<div class="md-h">${line.replace(/^#{1,4}\s+/, '')}</div>`)
    } else if (/^[-•*]\s+/.test(line)) {
      out.push(`<div class="md-li">• ${line.replace(/^[-•*]\s+/, '')}</div>`)
    } else if (/^\d+[.、)]\s*/.test(line)) {
      out.push(`<div class="md-li">${line}</div>`)
    } else {
      out.push(`<div class="md-p">${line}</div>`)
    }
  }
  return out.join('')
}

function formatTs(ts) {
  if (!ts) return '—'
  const d = new Date(Number(ts))
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

/** 展开 / 收起某条回答的参考知识区域 */
function toggleRefs(msg) {
  msg.refsOpen = !msg.refsOpen
}

/** 点击单条参考知识：打开详情弹窗并按 chunkId 拉取完整内容与元信息 */
function openReference(msg, r) {
  refDialog.index = r.index
  refDialog.ref = r
  refDialog.data = null
  refDialog.error = ''
  refDialog.fallbackNote = ''
  refDialog.loading = false
  refDialog.visible = true
  if (!r.chunkId) {
    // 兼容升级前保存的本地历史：没有 chunkId 时先用当时缓存的内容兜底
    refDialog.data = {
      title: r.title,
      category: r.category,
      level: r.level,
      levelLabel: r.levelLabel,
      fileType: r.fileType,
      chunkIndex: r.chunkIndex,
      content: r.content || r.excerpt || '',
      contentLength: r.contentLength ?? (r.content || r.excerpt || '').length,
      remark: ''
    }
    refDialog.fallbackNote = '该引用来自历史会话（升级前保存），当前仅展示当时缓存的内容片段'
    return
  }
  fetchRefDetail()
}

async function fetchRefDetail() {
  const chunkId = refDialog.ref?.chunkId
  if (!chunkId) return
  refDialog.loading = true
  refDialog.error = ''
  refDialog.fallbackNote = ''
  try {
    const res = await aiApi.reference(chunkId)
    if (!res?.data) throw new Error('未获取到该参考知识的详情')
    refDialog.data = res.data
  } catch (e) {
    refDialog.error = e?.message || '网络异常，请稍后重试'
  } finally {
    refDialog.loading = false
  }
}

async function copyRefContent() {
  const text = refDialog.data?.content || ''
  if (!text) return
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text)
    } else {
      const ta = document.createElement('textarea')
      ta.value = text
      ta.style.position = 'fixed'
      ta.style.opacity = '0'
      document.body.appendChild(ta)
      ta.select()
      document.execCommand('copy')
      document.body.removeChild(ta)
    }
    ElMessage.success('已复制完整内容')
  } catch (e) {
    ElMessage.error('复制失败，请手动选择文本复制')
  }
}

/** 是否只是「转人工」这类指令（不含实际问题），用于把上一条真实提问带给人工客服 */
function isTransferOnlyQuestion(q) {
  return /^\s*(我要|我想|请|帮我|麻烦)?\s*(转|转接|接|找|要|叫|呼叫)?\s*(到)?\s*(人工|真人)(客服|服务|坐席|专员)?[!！。.\s]*$/.test(q || '')
}

function mapHumanMsg(m) {
  return {
    id: m.id ?? `${Date.now()}-${Math.random()}`,
    sessionId: m.sessionId || '',
    from: m.from || 'system',
    senderId: m.senderId ?? null,
    senderName: m.senderName || '',
    content: m.content || '',
    createdAt: m.createdAt || m.time || Date.now()
  }
}

function appendHumanMessage(m) {
  const item = mapHumanMsg(m)
  if (human.messages.some((x) => x.id === item.id)) return
  human.messages.push(item)
  scrollToBottom()
}

function handleHumanStatus(status, info) {
  human.wsState = status
  if (status === 'open') {
    human.error = ''
  } else if (status === 'error') {
    human.error = info || '人工客服连接失败'
  }
}

function handleHumanEvent(ev) {
  if (!ev || !ev.type) return
  switch (ev.type) {
    case 'hello':
      human.onlineAgents = ev.onlineAgents ?? human.onlineAgents
      break
    case 'queued':
      human.status = 'waiting'
      human.sessionId = ev.sessionId || human.sessionId
      human.queuePosition = ev.position || 0
      human.onlineAgents = ev.onlineAgents ?? human.onlineAgents
      human.queueTip = ev.message || ''
      human.error = ''
      scrollToBottom()
      break
    case 'agent_joined':
      human.status = 'active'
      human.sessionId = ev.sessionId || human.sessionId
      human.agentName = ev.agent?.name || '人工客服'
      human.queuePosition = 0
      human.queueTip = ''
      human.error = ''
      ;(ev.messages || []).forEach(appendHumanMessage)
      ElMessage.success(`人工客服「${human.agentName}」已接入`)
      scrollToBottom()
      break
    case 'agent_transferred':
      human.status = 'active'
      human.agentName = ev.agent?.name || human.agentName
      if (ev.message) appendHumanMessage(ev.message)
      ElMessage.info(`已为您转接客服「${human.agentName}」`)
      break
    case 'agent_left':
      human.status = 'waiting'
      human.agentName = ''
      human.queueTip = ev.message || '客服暂时离线，正在为您重新分配'
      if (ev.message) appendHumanMessage({ id: `sys-${Date.now()}`, from: 'system', content: ev.message, createdAt: Date.now() })
      scrollToBottom()
      break
    case 'message':
      appendHumanMessage(ev)
      if (ev.sessionId && ev.sessionId !== human.sessionId) human.sessionId = ev.sessionId
      break
    case 'session_resumed':
      human.sessionId = ev.sessionId || ev.session?.id || human.sessionId
      human.status = ev.session?.status === 'ACTIVE' ? 'active' : 'waiting'
      human.agentName = ev.session?.agentName || ''
      human.messages = (ev.messages || []).map(mapHumanMsg)
      human.queuePosition = 0
      human.error = ''
      scrollToBottom()
      break
    case 'session_closed':
      if (human.status === 'idle') break
      human.status = 'ended'
      human.endedReason = ev.reason || '本次人工服务已结束，可继续向 AI 助手提问'
      human.queuePosition = 0
      ElMessage.info(ev.reason || '人工服务已结束')
      scrollToBottom()
      break
    case 'error':
      human.error = ev.message || '人工客服操作失败'
      if (ev.code === 'NO_SESSION') human.status = 'ended'
      break
    default:
      break
  }
}

function ensureHumanSocket() {
  if (humanWs) return humanWs
  humanWs = createHumanWsClient({ onEvent: handleHumanEvent, onStatus: handleHumanStatus })
  humanWs.setOpenHandler(() => {
    human.error = ''
    if (human.status === 'connecting' && human.pendingQuestion) {
      humanWs.send({
        type: 'transfer',
        question: human.pendingQuestion,
        aiConversationId: human.pendingConversationId || undefined
      })
      human.pendingQuestion = ''
      return
    }
    if ((human.status === 'waiting' || human.status === 'active') && human.sessionId) {
      humanWs.send({ type: 'resume', sessionId: human.sessionId })
    }
  })
  return humanWs
}

function startHumanTransfer(question, contextQuestion) {
  if (human.status === 'waiting' || human.status === 'active' || human.status === 'connecting') {
    return
  }
  const q = (contextQuestion || question || '').trim() || '用户希望转接人工客服'
  human.status = 'connecting'
  human.sessionId = ''
  human.agentName = ''
  human.messages = []
  human.input = ''
  human.queuePosition = 0
  human.queueTip = ''
  human.error = ''
  human.endedReason = ''
  human.lastQuestion = q.slice(0, 500)
  human.pendingQuestion = human.lastQuestion
  human.pendingConversationId = current.value && isPersistedId(current.value.id) ? current.value.id : ''
  human.conversationId = human.pendingConversationId
  const ws = ensureHumanSocket()
  if (ws.isOpen()) {
    ws.send({
      type: 'transfer',
      question: human.pendingQuestion,
      aiConversationId: human.pendingConversationId || undefined
    })
    human.pendingQuestion = ''
  } else {
    ws.connect()
  }
}

async function restoreHumanSession() {
  try {
    const res = await humanApi.current()
    const d = res?.data
    const s = d?.session
    if (!s) return
    human.sessionId = s.id
    human.agentName = s.agentName || ''
    human.status = s.status === 'ACTIVE' ? 'active' : 'waiting'
    human.queuePosition = d.position || 0
    human.onlineAgents = d.onlineAgents ?? human.onlineAgents
    human.messages = (d.messages || []).map(mapHumanMsg)
    human.lastQuestion = s.question || ''
    human.conversationId = s.aiConversationId || ''
    // 刷新/重新进入时自动定位到发起人工服务的那条 AI 会话
    if (human.conversationId && currentSession.value !== human.conversationId) {
      const target = sessions.value.find((x) => x.id === human.conversationId)
      if (target) {
        currentSession.value = target.id
        if (isPersistedId(target.id) && !target.loaded) loadSessionMessages(target.id)
      }
    }
    const ws = ensureHumanSocket()
    if (ws.isOpen()) {
      ws.send({ type: 'resume', sessionId: human.sessionId })
    } else {
      ws.connect()
    }
    scrollToBottom(true)
  } catch (e) {
    // 当前没有进行中的人工会话，或人工客服服务暂不可用
  }
}

function transferToHuman() {
  if (thinking.value) {
    ElMessage.warning('正在回答中，请稍候')
    return
  }
  if (isHumanBusy.value) return
  const text = inputText.value.trim()
  inputText.value = ''
  ask(text ? `${text}（转人工）` : '转人工')
}

function sendHumanMessage() {
  const text = human.input.trim()
  if (!text) return
  if (human.status !== 'active') {
    ElMessage.warning('等待人工客服接入后才能发送消息')
    return
  }
  if (text.length > 2000) {
    ElMessage.warning('消息过长，请控制在 2000 字以内')
    return
  }
  const ws = ensureHumanSocket()
  if (!ws.isOpen()) {
    human.error = '连接已断开，正在重连…'
    return
  }
  if (ws.send({ type: 'message', content: text, sessionId: human.sessionId })) {
    human.input = ''
    scrollToBottom(true)
  }
}

const humanEnter = createEnterSender()
const chatEnter = createEnterSender()

function onHumanKeydown(e) {
  if (humanEnter.shouldSend(e)) {
    e.preventDefault()
    sendHumanMessage()
  }
}

function cancelHumanTransfer() {
  const ws = ensureHumanSocket()
  if (!ws.send({ type: 'cancel_transfer' })) {
    human.error = ''
  }
  human.status = 'idle'
  human.sessionId = ''
  human.conversationId = ''
  human.agentName = ''
  human.messages = []
  human.queuePosition = 0
  human.queueTip = ''
}

function endHumanSession() {
  const ws = ensureHumanSocket()
  if (!ws.send({ type: 'end_session', sessionId: human.sessionId })) {
    human.error = '连接已断开，请稍后重试'
  }
}

/** 调后端 SSE 流式接口，按事件分发到 handlers: status / meta / delta / done */
async function streamChat(payload, handlers) {
  const base = import.meta.env.VITE_API_BASE_URL || '/api'
  const token = getToken()
  let resp
  try {
    resp = await fetch(`${base}/ai-serv/api/chat/stream`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'text/event-stream',
        ...(token ? { Authorization: `Bearer ${token}` } : {})
      },
      body: JSON.stringify(payload)
    })
  } catch (e) {
    throw new Error('无法连接 AI 客服服务，请检查网络或网关')
  }

  if (resp.status === 401) {
    clearAuth()
    window.dispatchEvent(new CustomEvent('auth:cleared'))
    ElMessage.error('登录已过期，请重新登录')
    router.replace({
      path: '/login',
      query: { redirect: window.location.pathname }
    })
    throw new Error('登录已过期，请重新登录')
  }
  if (!resp.ok) {
    let msg = `请求失败（HTTP ${resp.status}）`
    try {
      const j = await resp.json()
      if (j?.msg) msg = j.msg
    } catch (e) {
      // ignore
    }
    throw new Error(msg)
  }
  if (!resp.body) throw new Error('当前浏览器不支持流式响应')

  const reader = resp.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''

  const dispatch = (block) => {
    let event = 'message'
    const dataLines = []
    for (const line of block.split('\n')) {
      if (line.startsWith('event:')) event = line.slice(6).trim()
      else if (line.startsWith('data:')) dataLines.push(line.slice(5).trimStart())
    }
    if (!dataLines.length) return
    const raw = dataLines.join('\n')
    let data
    try {
      data = JSON.parse(raw)
    } catch (e) {
      data = raw
    }
    if (event === 'error') throw new Error(data?.msg || 'AI 回答失败')
    const fn = handlers?.[event]
    if (fn) fn(data)
  }

  try {
    while (true) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      let idx
      while ((idx = buffer.indexOf('\n\n')) >= 0) {
        const block = buffer.slice(0, idx).replace(/\r/g, '')
        buffer = buffer.slice(idx + 2)
        if (block.trim()) dispatch(block)
      }
    }
    const tail = buffer.replace(/\r/g, '')
    if (tail.trim()) dispatch(tail)
  } catch (e) {
    try {
      await reader.cancel()
    } catch (ignore) {
      // ignore
    }
    throw e
  }
}

async function ask(question, { pushUser = true } = {}) {
  if (!current.value) createLocalSession(true)
  const session = current.value
  const list = session.messages
  if (!Array.isArray(list)) session.messages = []
  const msgs = session.messages

  const now = Date.now()
  const prevUserQuestion = [...msgs].reverse().find((m) => m.role === 'user' && m.content && !m.error)?.content || ''
  if (pushUser) {
    msgs.push({ id: now, role: 'user', content: question, time: formatTime(now) })
  }
  // 历史上下文（服务端会话存储不可用时的兜底）：本轮提问之前的有效消息
  const history = msgs
    .slice(0, pushUser ? msgs.length - 1 : msgs.length)
    .filter((m) => (m.role === 'user' || m.role === 'assistant') && m.content && !m.error)
    .slice(-MAX_HISTORY)
    .map((m) => ({ role: m.role, content: m.content }))

  msgs.push({
    id: now + 1,
    role: 'assistant',
    content: '',
    time: formatTime(now),
    pending: true,
    statusText: '正在检索知识库…',
    references: [],
    refsOpen: false
  })
  const assistant = msgs[msgs.length - 1]

  if (!session.title || session.title === '新对话') {
    session.title = question.length > 18 ? question.slice(0, 18) + '…' : question
  }
  session.time = formatTime(now)
  session.updatedAt = now
  saveStore()
  scrollToBottom(true)
  thinking.value = true

  // 服务端会话：带 conversationId，由后端持久化并优先用服务端历史；本地临时会话首问由后端新建会话
  const conversationId = isPersistedId(session.id) ? session.id : undefined
  let needHumanTransfer = false

  try {
    await streamChat(
      { message: question, conversationId, history, useRag: useRag.value, topK: 5 },
      {
        status: (d) => {
          assistant.statusText = d?.text || ''
        },
        meta: (d) => {
          assistant.references = d?.references || []
          assistant.model = d?.model || assistant.model
          assistant.clearance = d?.clearance || ''
          if (d?.conversationId) bindConversationId(session, d.conversationId)
          scrollToBottom()
        },
        delta: (d) => {
          assistant.content += d?.content || ''
          scrollToBottom()
        },
        done: (d) => {
          assistant.pending = false
          assistant.statusText = ''
          if (d?.reply) assistant.content = d.reply
          assistant.latencyMs = d?.latencyMs
          assistant.model = d?.model || assistant.model
          if (d?.conversationId) bindConversationId(session, d.conversationId)
          if (d?.conversationTitle) session.title = d.conversationTitle
          assistant.synced = d?.memoryPersisted !== false
          if (d?.transfer) needHumanTransfer = true
        }
      }
    )
    if (!assistant.content) {
      assistant.error = true
      assistant.content = '回答失败：模型未返回内容，请重试'
    }
    if (needHumanTransfer) {
      const agentQuestion = isTransferOnlyQuestion(question) && prevUserQuestion ? prevUserQuestion : question
      startHumanTransfer(agentQuestion, agentQuestion)
    }
  } catch (e) {
    assistant.error = true
    const msg = e?.message || '网络异常，请稍后重试'
    assistant.content = assistant.content || `回答失败：${msg}`
  } finally {
    assistant.pending = false
    assistant.statusText = ''
    thinking.value = false
    saveStore()
    scrollToBottom()
  }
}

function sendMessage(preset) {
  if (guardHumanActive()) return
  if (thinking.value) return
  const text = (typeof preset === 'string' ? preset : inputText.value).trim()
  if (!text) return
  if (text.length > 2000) {
    ElMessage.warning('问题过长，请控制在 2000 字以内')
    return
  }
  if (typeof preset !== 'string') inputText.value = ''
  ask(text)
}

function retryMessage(msg) {
  if (guardHumanActive()) return
  if (thinking.value) return
  const session = current.value
  if (!session) return
  const list = session.messages
  const idx = list.indexOf(msg)
  if (idx < 0) return
  const userMsg = [...list.slice(0, idx)].reverse().find((m) => m.role === 'user')
  if (!userMsg) return
  list.splice(idx)
  saveStore()
  ask(userMsg.content, { pushUser: false })
}

function handleKeydown(e) {
  if (chatEnter.shouldSend(e)) {
    e.preventDefault()
    sendMessage()
  }
}

function guardBusy() {
  if (thinking.value) {
    ElMessage.warning('正在回答中，请稍候')
    return true
  }
  if (isHumanBusy.value) {
    ElMessage.warning('人工客服服务中，请先结束人工服务后再操作')
    return true
  }
  return false
}

async function newChat() {
  if (guardBusy()) return
  try {
    const res = await aiApi.createSession()
    const d = res?.data
    if (d?.id) {
      const s = mapSession(d)
      s.messages = []
      s.loaded = true
      s.time = '刚刚'
      sessions.value.unshift(s)
      currentSession.value = s.id
      saveStore()
      ElMessage.success('已创建新对话')
      return
    }
  } catch (e) {
    // 会话服务不可用：退回本地临时会话
  }
  createLocalSession(true)
  ElMessage.warning('会话服务暂不可用，已新建本地对话（回答可能不会保存到会话记录）')
}

function switchSession(id) {
  if (id === currentSession.value) return
  if (isHumanBusy.value) {
    ElMessage.warning('人工客服服务中，请先结束人工服务再切换会话')
    return
  }
  currentSession.value = id
  const s = sessions.value.find((x) => x.id === id)
  if (s && isPersistedId(s.id) && !s.loaded) {
    loadSessionMessages(s.id)
  }
  scrollToBottom(true)
}

async function deleteSession(id) {
  if (guardBusy()) return
  const s = sessions.value.find((x) => x.id === id)
  if (!s) return
  if (isPersistedId(id)) {
    try {
      await aiApi.deleteSession(id)
    } catch (e) {
      // 业务失败已由请求拦截器提示；保留会话避免状态不一致
      if (!String(e?.message || '').includes('不存在')) return
    }
  }
  removeSessionLocal(id)
}

async function clearChat() {
  if (guardBusy()) return
  const s = current.value
  if (!s) return
  if (isPersistedId(s.id)) {
    try {
      await aiApi.clearSession(s.id)
    } catch (e) {
      return
    }
  }
  s.messages = []
  s.messageCount = 0
  s.loaded = true
  // 清空对话时一并清理已结束的人工客服内联消息，避免残留
  if (human.status === 'ended') {
    human.status = 'idle'
    human.messages = []
    human.conversationId = ''
    human.agentName = ''
    human.endedReason = ''
    human.error = ''
  }
  saveStore()
  ElMessage.success('对话已清空')
}

onMounted(() => {
  loadStore()
  scrollToBottom(true)
  loadChatInfo()
  syncSessions()
  restoreHumanSession()
})

onBeforeUnmount(() => {
  if (humanWs) humanWs.close()
})
</script>

<style scoped>
.chat-page { height: calc(100vh - 116px); }
.chat-row { height: 100%; }
.side-col, .chat-col { height: 100%; }
.session-panel, .chat-panel { height: 100%; display: flex; flex-direction: column; }
/* 让卡片正文成为受限高度的纵向 flex 容器，消息列表才能真正内部滚动 */
.chat-panel :deep(.el-card__body) { flex: 1; min-height: 0; display: flex; flex-direction: column; padding: 0; overflow: hidden; }
.message-wrap { position: relative; flex: 1; min-height: 0; display: flex; flex-direction: column; }
.scroll-bottom-btn { position: absolute; left: 50%; bottom: 14px; transform: translateX(-50%); z-index: 5; box-shadow: 0 2px 10px rgba(64, 158, 255, 0.28); }
.scroll-btn-enter-active, .scroll-btn-leave-active { transition: opacity 0.18s ease, transform 0.18s ease; }
.scroll-btn-enter-from, .scroll-btn-leave-to { opacity: 0; transform: translate(-50%, 6px); }
.panel-header { display: flex; align-items: center; justify-content: space-between; }

.session-scroll { max-height: calc(100vh - 200px); overflow-y: auto; margin: -10px -6px; }
.session-empty { text-align: center; color: #909399; font-size: 13px; padding: 24px 0; }
.session-item { display: flex; align-items: center; gap: 10px; padding: 10px 8px; border-radius: 8px; cursor: pointer; position: relative; }
.session-item:hover { background: #f5f7fa; }
.session-item.active { background: #ecf5ff; }
.session-icon { width: 32px; height: 32px; border-radius: 8px; background: #e6f0ff; color: #409eff; display: flex; align-items: center; justify-content: center; font-size: 16px; flex-shrink: 0; }
.session-meta { flex: 1; min-width: 0; }
.session-title { font-size: 13px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.session-time { font-size: 11px; color: #909399; margin-top: 2px; }
.session-del { color: #c0c4cc; opacity: 0; transition: opacity 0.2s; }
.session-item:hover .session-del { opacity: 1; }

.chat-title { display: flex; align-items: center; gap: 8px; font-weight: 600; }
.chat-title .el-icon { color: #409eff; font-size: 18px; }
.offline-alert { margin: 10px 16px 0; }
.message-list { flex: 1; min-height: 0; overflow-y: auto; padding: 16px; background: #fafbfc; }
.message-list.is-empty { display: flex; flex-direction: column; justify-content: center; overflow-y: hidden; }
.detail-loading { display: flex; align-items: center; justify-content: center; gap: 8px; color: #909399; font-size: 13px; padding: 40px 0; }
.empty-chat { text-align: center; padding: 24px 20px; color: #909399; }
.empty-icon { font-size: 56px; color: #409eff; opacity: 0.6; }
.empty-chat h3 { color: var(--app-text); margin: 16px 0 6px; }
.empty-chat p { margin: 0 0 24px; }
.quick-questions { display: flex; flex-wrap: wrap; gap: 8px; justify-content: center; }

.message { display: flex; gap: 12px; margin-bottom: 20px; }
.message.user { flex-direction: row-reverse; }
.msg-avatar { flex-shrink: 0; }
.msg-body { max-width: 78%; min-width: 0; }
.msg-name { font-size: 12px; color: #909399; margin-bottom: 4px; display: flex; align-items: center; gap: 6px; }
.message.user .msg-name { justify-content: flex-end; }
.msg-model { transform: scale(0.9); }
.msg-content { background: #fff; padding: 10px 14px; border-radius: 8px; line-height: 1.65; font-size: 14px; box-shadow: 0 1px 3px rgba(0,0,0,0.04); word-break: break-word; }
.msg-content.is-error { background: #fef0f0; color: #f56c6c; border: 1px solid #fde2e2; }
.message.user .msg-content { background: #409eff; color: #fff; }
.msg-text :deep(.md-li) { padding-left: 4px; }
.msg-text :deep(.md-li + .md-li) { margin-top: 2px; }
.msg-text :deep(.md-h) { font-weight: 600; margin: 2px 0; }
.msg-text :deep(.md-gap) { height: 6px; }
.msg-text :deep(code) { background: #f4f4f5; padding: 0 4px; border-radius: 3px; font-size: 13px; }
.msg-text :deep(strong) { font-weight: 600; }
.msg-status { font-size: 12px; color: #909399; margin-top: 6px; }
.msg-retry { margin-top: 4px; }
.msg-time { font-size: 11px; color: #c0c4cc; margin-top: 4px; }
.message.user .msg-time { text-align: right; }

.msg-refs { margin-top: 8px; background: #f7f9fc; border: 1px solid #e8eef7; border-radius: 8px; overflow: hidden; }
.refs-head { display: flex; align-items: center; gap: 5px; padding: 8px 10px; font-size: 12px; color: #606266; font-weight: 600; cursor: pointer; user-select: none; transition: background 0.15s; }
.refs-head:hover { background: #eef4fc; }
.refs-arrow { color: #909399; transition: transform 0.2s; }
.refs-count { min-width: 18px; height: 18px; padding: 0 5px; border-radius: 9px; background: #409eff; color: #fff; font-size: 11px; font-weight: 600; line-height: 18px; text-align: center; }
.refs-clearance { margin-left: auto; font-weight: 400; color: #909399; }
.refs-toggle { font-weight: 400; color: #409eff; }
.refs-body { padding: 0 10px 8px; border-top: 1px dashed #e4eaf3; }
.ref-item { padding: 8px 8px; margin: 0 -8px; border-radius: 6px; cursor: pointer; transition: background 0.15s; }
.ref-item + .ref-item { border-top: 1px dashed #e4eaf3; }
.ref-item:hover { background: #eef4fc; }
.ref-head { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; font-size: 12px; }
.ref-no { color: #409eff; font-weight: 600; }
.ref-title { font-weight: 600; color: #303133; }
.ref-score { color: #909399; margin-left: auto; }
.ref-excerpt { font-size: 12px; color: #606266; line-height: 1.6; margin-top: 3px; }
.ref-more { display: flex; align-items: center; gap: 2px; font-size: 11px; color: #409eff; margin-top: 4px; opacity: 0.85; }
.ref-item:hover .ref-more { opacity: 1; }
.ref-more .el-icon { font-size: 11px; }

.typing { display: flex; gap: 4px; align-items: center; height: 24px; }
.typing span { width: 6px; height: 6px; border-radius: 50%; background: #909399; animation: blink 1.2s infinite; }
.typing span:nth-child(2) { animation-delay: 0.2s; }
.typing span:nth-child(3) { animation-delay: 0.4s; }
@keyframes blink { 0%, 60%, 100% { opacity: 0.3; } 30% { opacity: 1; } }

.input-area { border-top: 1px solid var(--app-border); padding: 12px 16px; background: #fff; }
.input-area.is-human { background: #f6fbf3; }
/* ===== 人工客服会话内联展示（不再弹小窗） ===== */
.human-divider { display: flex; align-items: center; gap: 10px; margin: -4px 0 18px; color: #67c23a; font-size: 12px; }
.human-divider::before, .human-divider::after { content: ''; flex: 1; height: 1px; background: #e1f3d8; }
.human-divider span { padding: 3px 12px; border-radius: 12px; background: #f0f9eb; border: 1px solid #e1f3d8; font-weight: 600; }
.human-sys-inline { text-align: center; font-size: 12px; color: #909399; background: #f0f2f5; border-radius: 10px; padding: 4px 10px; margin: 10px auto; width: fit-content; max-width: 90%; }
.human-msg-content { white-space: pre-wrap; word-break: break-word; }
.human-msg-content.is-agent { background: #f0f9eb; border: 1px solid #e1f3d8; }
.message.agent .msg-avatar { background: #67c23a; }
.human-active-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; margin-bottom: 10px; }
.human-waiting-box { display: flex; align-items: center; gap: 10px; padding: 8px 4px; }
.human-waiting-box .takeover-text { flex: 1; }
.waiting-icon { font-size: 22px; color: #e6a23c; flex-shrink: 0; }
.ended-alert { margin-bottom: 10px; }
.input-buttons { display: flex; gap: 8px; align-items: center; }
.takeover-info { display: flex; align-items: center; gap: 12px; min-width: 260px; flex: 1; }
.takeover-icon { font-size: 24px; color: #67c23a; flex-shrink: 0; }
.takeover-text { min-width: 0; }
.takeover-title { font-size: 14px; font-weight: 600; color: #303133; }
.takeover-desc { margin-top: 3px; font-size: 12px; color: #909399; }
.input-footer { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-top: 8px; }
.input-options { display: flex; align-items: center; gap: 6px; min-width: 0; flex-wrap: wrap; }
.rag-label { font-size: 12px; color: #606266; }
.input-tip { font-size: 12px; color: #c0c4cc; }
.send-icon { margin-left: 4px; }
</style>

<!-- 参考知识详情弹窗被 teleport 到 body，样式不加 scoped -->
<style>
.ref-detail-dialog .el-dialog__body { padding: 8px 20px 12px; max-height: 68vh; overflow-y: auto; }
.ref-detail-dialog .ref-dialog-head { display: flex; align-items: center; gap: 6px; min-width: 0; }
.ref-detail-dialog .ref-dialog-no { color: #409eff; font-weight: 700; flex-shrink: 0; }
.ref-detail-dialog .ref-dialog-name { font-size: 16px; font-weight: 600; color: var(--app-text, #303133); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ref-detail-dialog .ref-dialog-tags { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 12px; }
.ref-detail-dialog .ref-dialog-alert { margin-bottom: 12px; }
.ref-detail-dialog .ref-dialog-loading { display: flex; align-items: center; gap: 6px; color: #909399; font-size: 13px; padding: 28px 0; justify-content: center; }
.ref-detail-dialog .ref-section-title { display: flex; align-items: center; justify-content: space-between; font-size: 13px; font-weight: 600; color: var(--app-text, #303133); margin: 14px 0 8px; padding-left: 8px; border-left: 3px solid #409eff; line-height: 1.2; }
.ref-detail-dialog .ref-char-count { font-weight: 400; font-size: 12px; color: #909399; }
.ref-detail-dialog .ref-full-content { white-space: pre-wrap; word-break: break-word; font-size: 13px; line-height: 1.75; color: #303133; background: #f7f9fc; border: 1px solid #e8eef7; border-radius: 8px; padding: 12px 14px; max-height: 38vh; overflow-y: auto; }
.ref-detail-dialog .ref-mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 12px; word-break: break-all; }
</style>

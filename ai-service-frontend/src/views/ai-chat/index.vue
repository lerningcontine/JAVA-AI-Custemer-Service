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
                <el-tag size="small" type="success" effect="light">在线</el-tag>
              </div>
              <div class="chat-actions">
                <el-tooltip content="清空当前对话"><el-button size="small" :icon="Delete" @click="clearChat" /></el-tooltip>
              </div>
            </div>
          </template>

          <!-- 消息列表 -->
          <div class="message-list" ref="messageListRef">
            <div v-if="messages.length === 0" class="empty-chat">
              <el-icon class="empty-icon"><Robot /></el-icon>
              <h3>您好，我是 AI 智能客服助手</h3>
              <p>有什么可以帮您的吗？试着问我一个问题吧。</p>
              <div class="quick-questions">
                <el-button v-for="q in quickQuestions" :key="q" size="small" round @click="sendMessage(q)">{{ q }}</el-button>
              </div>
            </div>
            <div v-for="msg in messages" :key="msg.id" class="message" :class="msg.role">
              <el-avatar :size="34" class="msg-avatar" :style="{ background: msg.role === 'user' ? '#409eff' : '#67c23a' }">
                <el-icon><component :is="msg.role === 'user' ? 'User' : 'Robot'" /></el-icon>
              </el-avatar>
              <div class="msg-body">
                <div class="msg-name">{{ msg.role === 'user' ? '我' : 'AI 助手' }}</div>
                <div class="msg-content">{{ msg.content }}</div>
                <div class="msg-time">{{ msg.time }}</div>
              </div>
            </div>
            <div v-if="thinking" class="message assistant">
              <el-avatar :size="34" class="msg-avatar" style="background:#67c23a"><el-icon><Robot /></el-icon></el-avatar>
              <div class="msg-body">
                <div class="msg-name">AI 助手</div>
                <div class="msg-content typing"><span></span><span></span><span></span></div>
              </div>
            </div>
          </div>

          <!-- 输入区 -->
          <div class="input-area">
            <el-input
              v-model="inputText"
              type="textarea"
              :rows="3"
              resize="none"
              placeholder="请输入您的问题，按 Ctrl + Enter 发送"
              @keydown="handleKeydown"
            />
            <div class="input-footer">
              <span class="input-tip">AI 回复仅供演示参考</span>
              <el-button type="primary" :loading="thinking" :disabled="!inputText.trim()" @click="sendMessage()">
                发送<el-icon class="send-icon"><Promotion /></el-icon>
              </el-button>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup>
import { ref, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus, Delete, Promotion } from '@element-plus/icons-vue'
import { aiQuickQuestions } from '@/utils/mock'

const sessions = ref([
  { id: 1, title: '密码重置咨询', time: '刚刚' },
  { id: 2, title: '退款流程咨询', time: '昨天' }
])
const currentSession = ref(1)
const messages = ref([])
const inputText = ref('')
const thinking = ref(false)
const messageListRef = ref(null)
const quickQuestions = aiQuickQuestions

// 模拟 AI 回复（后端 ai-service 尚未实现）
const replyMap = {
  '密码': '重置登录密码很简单：进入登录页点击"忘记密码"，通过注册邮箱验证身份后即可设置新密码。如果邮箱无法使用，请联系管理员协助重置。',
  '退款': '订单退款一般在申请通过后 3-7 个工作日内原路退回。您可以在"我的订单"中查看退款进度，如有疑问我可以帮您转接人工客服。',
  '发票': '开具发票请进入"个人中心 - 发票管理"，填写发票信息后提交。电子发票将在 1 个工作日内发送至您的邮箱。',
  '会员': '会员享有专属折扣、优先客服、免运费等权益。您可以在"会员中心"查看完整权益列表和有效期。',
  '配送': '我们支持全国大部分地区配送，偏远地区可能延迟。具体配送范围可在下单时输入地址查询。'
}

function getReply(text) {
  for (const key of Object.keys(replyMap)) {
    if (text.includes(key)) return replyMap[key]
  }
  return '您好，感谢您的咨询！这是一个演示版本的 AI 回复。后端 AI 服务接口（ai-service）正在开发中，接入后将为您提供更专业的智能应答。您也可以点击"人工客服"获得真人协助。'
}

function nowTime() {
  return new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
}

function scrollToBottom() {
  nextTick(() => {
    if (messageListRef.value) {
      messageListRef.value.scrollTop = messageListRef.value.scrollHeight
    }
  })
}

async function sendMessage(preset) {
  const text = (preset || inputText.value).trim()
  if (!text || thinking.value) return
  messages.value.push({ id: Date.now(), role: 'user', content: text, time: nowTime() })
  inputText.value = ''
  scrollToBottom()
  thinking.value = true
  await new Promise((resolve) => setTimeout(resolve, 800 + Math.random() * 600))
  messages.value.push({ id: Date.now() + 1, role: 'assistant', content: getReply(text), time: nowTime() })
  thinking.value = false
  scrollToBottom()
}

function handleKeydown(e) {
  if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
    e.preventDefault()
    sendMessage()
  }
}

function newChat() {
  const id = Date.now()
  sessions.value.unshift({ id, title: '新对话', time: '刚刚' })
  currentSession.value = id
  messages.value = []
  ElMessage.success('已创建新对话')
}

function switchSession(id) {
  currentSession.value = id
  // 演示：切换会话保留当前消息，实际应按 sessionId 从后端加载
}

function deleteSession(id) {
  sessions.value = sessions.value.filter((s) => s.id !== id)
  if (currentSession.value === id) {
    messages.value = []
    if (sessions.value.length) currentSession.value = sessions.value[0].id
  }
}

function clearChat() {
  messages.value = []
  ElMessage.success('对话已清空')
}
</script>

<style scoped>
.chat-page { height: calc(100vh - 116px); }
.chat-row { height: 100%; }
.side-col, .chat-col { height: 100%; }
.session-panel, .chat-panel { height: 100%; display: flex; flex-direction: column; }
.panel-header { display: flex; align-items: center; justify-content: space-between; }

.session-scroll { max-height: calc(100vh - 200px); overflow-y: auto; margin: -10px -6px; }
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
.message-list { flex: 1; overflow-y: auto; padding: 16px; background: #fafbfc; }
.empty-chat { text-align: center; padding: 50px 20px; color: #909399; }
.empty-icon { font-size: 56px; color: #409eff; opacity: 0.6; }
.empty-chat h3 { color: var(--app-text); margin: 16px 0 6px; }
.empty-chat p { margin: 0 0 24px; }
.quick-questions { display: flex; flex-wrap: wrap; gap: 8px; justify-content: center; }

.message { display: flex; gap: 12px; margin-bottom: 20px; }
.message.user { flex-direction: row-reverse; }
.msg-avatar { flex-shrink: 0; }
.msg-body { max-width: 70%; }
.msg-name { font-size: 12px; color: #909399; margin-bottom: 4px; }
.message.user .msg-name { text-align: right; }
.msg-content { background: #fff; padding: 10px 14px; border-radius: 8px; line-height: 1.6; font-size: 14px; box-shadow: 0 1px 3px rgba(0,0,0,0.04); word-break: break-word; }
.message.user .msg-content { background: #409eff; color: #fff; }
.msg-time { font-size: 11px; color: #c0c4cc; margin-top: 4px; }
.message.user .msg-time { text-align: right; }

.typing { display: flex; gap: 4px; align-items: center; height: 38px; }
.typing span { width: 6px; height: 6px; border-radius: 50%; background: #909399; animation: blink 1.2s infinite; }
.typing span:nth-child(2) { animation-delay: 0.2s; }
.typing span:nth-child(3) { animation-delay: 0.4s; }
@keyframes blink { 0%, 60%, 100% { opacity: 0.3; } 30% { opacity: 1; } }

.input-area { border-top: 1px solid var(--app-border); padding: 12px 16px; background: #fff; }
.input-footer { display: flex; align-items: center; justify-content: space-between; margin-top: 8px; }
.input-tip { font-size: 12px; color: #c0c4cc; }
.send-icon { margin-left: 4px; }
</style>

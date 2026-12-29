import { getToken } from '@/utils/auth'

/**
 * 人工客服 WebSocket 地址：默认直连 Netty 服务（ws://<host>:8031/ws?token=访问令牌）。
 * 可通过环境变量 VITE_HUMAN_WS_URL 覆盖（例如 wss://domain.com/human-ws）。
 */
export function buildHumanWsUrl() {
  const envBase = import.meta.env.VITE_HUMAN_WS_URL
  const base = envBase || `${window.location.protocol === 'https:' ? 'wss' : 'ws'}://${window.location.hostname || '127.0.0.1'}:8031`
  const token = getToken()
  return `${String(base).replace(/\/+$/, '')}/ws?token=${encodeURIComponent(token || '')}`
}

/**
 * 人工客服 WebSocket 客户端：自动重连（指数退避，最多 5 次）、心跳 ping（25s）。
 * @param {{ onEvent?: (data: object) => void, onStatus?: (status: string, info?: any) => void }} options
 * status: connecting | open | reconnecting | closed | error
 */
export function createHumanWsClient({ onEvent, onStatus } = {}) {
  let ws = null
  let closedByUser = false
  let retry = 0
  let reconnectTimer = null
  let pingTimer = null
  let openHandler = null

  function cleanupSocket() {
    clearTimeout(reconnectTimer)
    reconnectTimer = null
    stopPing()
    if (ws) {
      const old = ws
      ws = null
      old.onopen = null
      old.onmessage = null
      old.onclose = null
      old.onerror = null
      try {
        old.close()
      } catch (e) {
        // ignore
      }
    }
  }

  function startPing() {
    stopPing()
    pingTimer = setInterval(() => {
      send({ type: 'ping' })
    }, 25000)
  }

  function stopPing() {
    if (pingTimer) {
      clearInterval(pingTimer)
      pingTimer = null
    }
  }

  function scheduleReconnect() {
    clearTimeout(reconnectTimer)
    const delay = Math.min(8000, 600 * Math.pow(1.7, retry))
    retry += 1
    reconnectTimer = setTimeout(() => {
      if (!closedByUser) connect()
    }, delay)
  }

  function connect() {
    if (!getToken()) {
      onStatus?.('error', '未登录，请先登录后再使用人工客服')
      return
    }
    if (ws && (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING)) {
      return
    }
    closedByUser = false
    cleanupSocket()
    onStatus?.('connecting')
    let socket
    try {
      socket = new WebSocket(buildHumanWsUrl())
    } catch (e) {
      onStatus?.('error', '无法创建人工客服连接')
      scheduleReconnect()
      return
    }
    ws = socket
    socket.onopen = () => {
      if (ws !== socket) return
      retry = 0
      onStatus?.('open')
      startPing()
      try {
        openHandler?.()
      } catch (e) {
        // ignore handler errors
      }
    }
    socket.onmessage = (ev) => {
      let data
      try {
        data = JSON.parse(ev.data)
      } catch (e) {
        return
      }
      if (data?.type === 'pong') return
      try {
        onEvent?.(data)
      } catch (e) {
        // ignore handler errors
      }
    }
    socket.onclose = () => {
      if (ws !== socket) return
      ws = null
      stopPing()
      if (closedByUser) {
        onStatus?.('closed')
        return
      }
      if (retry >= 5) {
        onStatus?.('error', '人工客服实时连接已断开：请确认已登录且人工客服服务（8031）正在运行')
        return
      }
      onStatus?.('reconnecting', { attempt: retry + 1 })
      scheduleReconnect()
    }
    socket.onerror = () => {
      // 具体错误由 onclose 统一重连处理
    }
  }

  function close() {
    closedByUser = true
    cleanupSocket()
    onStatus?.('closed')
  }

  function send(obj) {
    if (ws && ws.readyState === WebSocket.OPEN) {
      try {
        ws.send(JSON.stringify(obj))
        return true
      } catch (e) {
        return false
      }
    }
    return false
  }

  function isOpen() {
    return !!ws && ws.readyState === WebSocket.OPEN
  }

  function setOpenHandler(fn) {
    openHandler = typeof fn === 'function' ? fn : null
  }

  return { connect, close, send, isOpen, setOpenHandler }
}

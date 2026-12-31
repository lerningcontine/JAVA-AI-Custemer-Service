/**
 * 回车发送的输入法兼容处理。
 *
 * 规则：
 * - 单独按 Enter：发送消息；
 * - Shift + Enter / Alt + Enter：换行，不发送；
 * - Ctrl / Cmd + Enter：兼容旧习惯，也发送；
 * - 中文等输入法组合输入期间（选词/候选状态）按 Enter 只确认候选词，绝不发送：
 *   通过 isComposing / keyCode 229 / key === 'Process' 判断，并额外用 compositionstart/compositionend
 *   兜底部分浏览器（Safari 等）在 compositionend 后紧接触发 Enter keydown 的情况。
 */
export function createEnterSender() {
  let composing = false
  let composedAt = 0

  return {
    onCompositionStart() {
      composing = true
    },
    onCompositionEnd() {
      composing = false
      composedAt = Date.now()
    },
    /** 该键盘事件是否应触发发送 */
    shouldSend(e) {
      if (!e || e.key !== 'Enter') return false
      if (composing || e.isComposing || e.keyCode === 229 || e.key === 'Process') return false
      // 输入法刚结束组字时浏览器可能紧接着派发 Enter，避免误发送
      if (composedAt && Date.now() - composedAt < 60) return false
      if (e.shiftKey || e.altKey) return false
      return true
    }
  }
}

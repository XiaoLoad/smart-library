/**
 * AI 助手页 · 朗读回答
 *
 * 用浏览器自带的语音合成（Web Speech API）把助手回答读出来：不需要后端，也不产生费用。
 * · 只有浏览器提供中文语音时才显示入口（部分系统没有安装中文语音包）
 * · Chrome 的合成引擎读十几秒后会被超时掐断，所以按句切块、逐块排队
 * · 同一时间只读一条消息：所有消息实例共享这份状态
 */
import { ref, onBeforeUnmount, onDeactivated } from 'vue'

/** 正在朗读的消息 id */
const speakingId = ref(null)
/** 浏览器是否提供中文语音 */
const supported = ref(false)
let voices = []
let listening = false

const loadVoices = () => {
  const synth = window.speechSynthesis
  if (!synth) return
  // 部分浏览器首次取到的是空列表，要等 voiceschanged 事件
  const list = synth.getVoices() || []
  if (list.length) voices = list
  supported.value = voices.some((v) => /^zh/i.test(v.lang || ''))
}

const pickVoice = () =>
  voices.find((v) => /^zh[-_]CN/i.test(v.lang || '')) || voices.find((v) => /^zh/i.test(v.lang || ''))

/** Markdown → 适合朗读的纯文本：代码块只读一句提示，表格、链接地址与各种标记都去掉 */
const toSpeech = (text) => String(text || '')
  .replace(/```[\s\S]*?```/g, '，这里有一段代码，略过。')
  .replace(/^\s*```[\s\S]*$/gm, '，这里有一段代码，略过。')
  .replace(/^\s*\|.*$/gm, '')
  .replace(/`([^`]*)`/g, '$1')
  .replace(/!\[[^\]]*\]\([^)]*\)/g, '')
  .replace(/\[([^\]]*)\]\([^)]*\)/g, '$1')
  .replace(/(^|\n)\s*(>|#{1,6}\s|[-*+]\s|\d+\.\s)/g, '$1')
  .replace(/[*_~]/g, '')
  .replace(/\s+/g, ' ')
  .trim()

export function useSpeech() {
  if (typeof window !== 'undefined' && 'speechSynthesis' in window) {
    loadVoices()
    if (!listening) {
      listening = true
      window.speechSynthesis.addEventListener?.('voiceschanged', loadVoices)
    }
  }

  const stop = () => {
    if ('speechSynthesis' in window) window.speechSynthesis.cancel()
    speakingId.value = null
  }

  /** 开始朗读某条消息；它正在朗读时则停止 */
  const toggle = (id, text) => {
    if (speakingId.value === id) {
      stop()
      return
    }
    const synth = window.speechSynthesis
    if (!synth || !supported.value) return
    stop()
    const plain = toSpeech(text)
    if (!plain) return
    // 按句切块：每块读完后接着排下一块
    const chunks = plain.match(/[^。！？；!?\n]+[。！？；!?]?/g) || [plain]
    const voice = pickVoice()
    speakingId.value = id
    let i = 0
    const next = () => {
      if (speakingId.value !== id) return // 中途被停止，或切到了别的消息
      if (i >= chunks.length) {
        speakingId.value = null
        return
      }
      const u = new SpeechSynthesisUtterance(chunks[i++])
      u.lang = voice?.lang || 'zh-CN'
      if (voice) u.voice = voice
      u.rate = 1.05
      u.onend = next
      u.onerror = () => { speakingId.value = null }
      synth.speak(u)
    }
    next()
  }

  // 切到别的页面（本页被 keep-alive 缓存）或消息被移除时停止朗读
  onDeactivated(stop)
  onBeforeUnmount(stop)

  return { supported, speakingId, toggle }
}

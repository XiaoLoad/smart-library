/**
 * AI 助手页 · 语音输入状态机
 *
 * idle ──点麦克风──▶ recording ──结束──▶ transcribing ──▶ idle
 *                       │
 *                       └──取消 / Esc──▶ idle（丢弃录音，释放麦克风）
 *
 * 文本回填输入框供用户修改，不直接触发发送。
 * 录音失败、识别为空等原因以内联提示呈现（带重试），不再只靠一闪而过的全局提示。
 */
import { ref, computed, onBeforeUnmount, onDeactivated } from 'vue'
import { asrApi } from '@/api'
import { VoiceRecorder } from './voiceRecorder'

const MAX_SEC = 120
const INFO_DISMISS_MS = 4000

export function useVoiceInput({ onText } = {}) {
  const available = ref(false)
  const phase = ref('idle') // idle | recording | transcribing
  const elapsedSec = ref(0)
  const level = ref(0)      // 平滑后的音量 0~1
  const message = ref(null) // { text, tone: 'error' | 'info', retry?: boolean }

  let recorder = null
  let tickTimer = null
  let raf = 0
  let dismissTimer = 0
  let lastBlob = null // 最近一段录音，转写失败时供重试

  const recording = computed(() => phase.value === 'recording')
  const transcribing = computed(() => phase.value === 'transcribing')

  /** 麦克风按钮是否显示由后端渠道配置决定；查询失败只是隐藏按钮，不影响聊天 */
  const checkStatus = async () => {
    try {
      const data = await asrApi.status()
      available.value = !!data?.available
    } catch {
      available.value = false
    }
  }

  const setMessage = (msg) => {
    clearTimeout(dismissTimer)
    message.value = msg
    if (msg?.tone === 'info') {
      dismissTimer = setTimeout(() => { message.value = null }, INFO_DISMISS_MS)
    }
  }
  const clearMessage = () => setMessage(null)

  const stopTimers = () => {
    clearInterval(tickTimer)
    tickTimer = null
    cancelAnimationFrame(raf)
    raf = 0
  }

  const detachKeys = () => window.removeEventListener('keydown', onKeydown, true)

  const onKeydown = (e) => {
    if (e.key !== 'Escape') return
    e.stopPropagation()
    cancel()
  }

  async function start() {
    if (phase.value !== 'idle') return
    setMessage(null)
    recorder = new VoiceRecorder({
      maxDurationMs: MAX_SEC * 1000,
      onMaxDuration: (result) => {
        setMessage({ text: `已达 ${MAX_SEC} 秒上限，自动开始转写`, tone: 'info' })
        finishAsr(result)
      },
    })
    try {
      await recorder.start()
    } catch (e) {
      recorder = null
      setMessage({ text: e?.message || '麦克风启动失败', tone: 'error' })
      return
    }
    phase.value = 'recording'
    elapsedSec.value = 0
    level.value = 0
    tickTimer = setInterval(() => { elapsedSec.value += 1 }, 1000)
    window.addEventListener('keydown', onKeydown, true)
    const loop = () => {
      if (phase.value !== 'recording') return
      const target = Math.min(1, (recorder?.readLevel() ?? 0) * 5)
      // 快起慢落：出声时电平条立刻抬起来，停顿后缓缓落下
      level.value += (target - level.value) * (target > level.value ? 0.5 : 0.12)
      raf = requestAnimationFrame(loop)
    }
    raf = requestAnimationFrame(loop)
  }

  /** 用户主动结束 */
  function finish() {
    if (phase.value !== 'recording') return
    finishAsr(recorder?.stop())
  }

  /** 录音收尾：停表并释放麦克风，再决定是否上传 */
  function finishAsr(result) {
    stopTimers()
    detachKeys()
    recorder = null
    phase.value = 'idle'
    level.value = 0
    if (!result) return
    if (result.durationMs < 600) {
      setMessage({ text: '录音时间太短，请点一下麦克风后正常说话', tone: 'info' })
      return
    }
    transcribe(result.blob)
  }

  function cancel() {
    if (phase.value !== 'recording') return
    recorder?.cancel()
    recorder = null
    stopTimers()
    detachKeys()
    phase.value = 'idle'
    level.value = 0
    setMessage({ text: '已取消这段录音', tone: 'info' })
  }

  async function transcribe(blob) {
    lastBlob = blob
    phase.value = 'transcribing'
    setMessage(null)
    try {
      // 不传 language：由服务商自动识别语种，多余表单字段有被上游拒绝的风险
      const data = await asrApi.transcribe(new File([blob], 'speech.wav', { type: 'audio/wav' }))
      const text = (data?.text || '').trim()
      if (!text) {
        setMessage({ text: '没有识别到语音内容，请靠近麦克风再说一次', tone: 'info' })
        return
      }
      onText?.(text)
      setMessage({ text: '已转成文字，可以修改后再发送', tone: 'info' })
    } catch (e) {
      // 请求层已弹出后端返回的原因；这里保留录音，给出可以重试的入口
      const reason = e?.code === 'ECONNABORTED' ? '转写超时，请缩短录音后重试' : `转写没有成功${e?.message ? `：${e.message}` : ''}`
      setMessage({ text: reason, tone: 'error', retry: true })
    } finally {
      phase.value = 'idle'
    }
  }

  /** 用最近一段录音重试转写 */
  function retry() {
    if (lastBlob && phase.value === 'idle') transcribe(lastBlob)
  }

  const dispose = () => {
    clearTimeout(dismissTimer)
    if (phase.value === 'recording') {
      recorder?.cancel()
      recorder = null
      stopTimers()
      detachKeys()
      phase.value = 'idle'
    }
  }

  // 页面被 keep-alive 缓存：切走时如果还在录音，直接释放麦克风，
  // 否则录音会一直持续到上限，再把文字写进用户早已离开的页面
  onDeactivated(dispose)
  onBeforeUnmount(dispose)

  return {
    available,
    phase,
    recording,
    transcribing,
    elapsedSec,
    level,
    message,
    checkStatus,
    start,
    finish,
    cancel,
    retry,
    clearMessage,
  }
}

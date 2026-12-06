/**
 * 页面专用麦克风录音器：采集 PCM → 停止时编码 16bit 单声道 WAV。
 *
 * 与悬浮球面板共用的 utils/recorder.js 相比有两处差别，都是为了语音输入的体验：
 * 1. 静音输出。ScriptProcessorNode 必须接到 destination 才会被持续拉取数据，
 *    但直接相连会把麦克风声音送到扬声器（外放时用户会听到自己的回声）。
 *    这里经过一个增益为 0 的节点接地，图保持活跃而扬声器不出声。
 * 2. 暴露电平。串联一个 AnalyserNode，readLevel() 给出实时音量，供录音面板画电平条。
 *
 * 采样率策略同原实现：优先创建 16kHz AudioContext，浏览器若忽略该参数则按实际采样率写 WAV 头。
 */
export class VoiceRecorder {
  /**
   * @param {object} [options]
   * @param {number} [options.maxDurationMs] 最长录音时长（默认 120000，对齐云端转写上限）
   * @param {(result: {blob: Blob, durationMs: number}) => void} [options.onMaxDuration]
   *        达到最长时长自动停止时的回调（与手动 stop() 返回同一结构）
   */
  constructor({ maxDurationMs = 120000, onMaxDuration } = {}) {
    this.maxDurationMs = maxDurationMs
    this.onMaxDuration = onMaxDuration
    this.recording = false
    this.stream = null
    this.ctx = null
    this.analyser = null
    this.processor = null
    this.source = null
    this.sink = null
    this.chunks = []
    this.sampleRate = 16000
    this.startedAt = 0
    this.maxTimer = null
    this.levelBuf = null
  }

  /** 开始录音。麦克风被拒/无设备/非安全环境时抛出带用户可读文案的异常 */
  async start() {
    if (this.recording) return
    if (!navigator.mediaDevices?.getUserMedia) {
      throw new Error('当前浏览器不支持录音，请改用 Chrome 或 Edge 并通过 localhost 访问')
    }
    let stream
    try {
      stream = await navigator.mediaDevices.getUserMedia({
        audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true },
      })
    } catch (e) {
      if (e?.name === 'NotAllowedError') throw new Error('麦克风权限被拒绝，请在浏览器地址栏的权限设置里允许后重试')
      if (e?.name === 'NotFoundError') throw new Error('没有检测到可用的麦克风')
      throw new Error('麦克风启动失败，请检查设备后重试')
    }
    try {
      this.ctx = new (window.AudioContext || window.webkitAudioContext)({ sampleRate: 16000 })
    } catch {
      // 个别浏览器不接受指定采样率：退回默认采样率，WAV 头按实际值写
      this.ctx = new (window.AudioContext || window.webkitAudioContext)()
    }
    this.sampleRate = this.ctx.sampleRate
    this.chunks = []
    this.stream = stream
    this.source = this.ctx.createMediaStreamSource(stream)
    this.analyser = this.ctx.createAnalyser()
    this.analyser.fftSize = 1024
    // ScriptProcessorNode 虽已废弃，但无需额外的 worklet 模块文件，单文件即可跨浏览器工作；
    // 缓冲 4096 帧（16kHz 下约 256ms），CPU 开销可忽略
    this.processor = this.ctx.createScriptProcessor(4096, 1, 1)
    this.processor.onaudioprocess = (e) => {
      // 复制一份：底层缓冲区会被复用
      this.chunks.push(new Float32Array(e.inputBuffer.getChannelData(0)))
    }
    this.sink = this.ctx.createGain()
    this.sink.gain.value = 0
    this.source.connect(this.analyser)
    this.analyser.connect(this.processor)
    this.processor.connect(this.sink)
    this.sink.connect(this.ctx.destination)
    if (this.ctx.state === 'suspended') this.ctx.resume().catch(() => {})
    this.recording = true
    this.startedAt = Date.now()
    this.maxTimer = setTimeout(() => {
      if (!this.recording) return
      const result = this._finish()
      this.onMaxDuration?.(result)
    }, this.maxDurationMs)
  }

  /** 当前音量（RMS，0~1）。未在录音时返回 0 */
  readLevel() {
    if (!this.analyser || !this.recording) return 0
    const buf = (this.levelBuf ??= new Float32Array(this.analyser.fftSize))
    this.analyser.getFloatTimeDomainData(buf)
    let sum = 0
    for (let i = 0; i < buf.length; i++) sum += buf[i] * buf[i]
    return Math.sqrt(sum / buf.length)
  }

  /** 停止并返回 WAV；未在录音中返回 null */
  stop() {
    if (!this.recording) return null
    return this._finish()
  }

  /** 取消录音：丢弃数据并释放麦克风，不产生 WAV */
  cancel() {
    if (!this.recording) return
    this.recording = false
    clearTimeout(this.maxTimer)
    this.chunks = []
    this._release()
  }

  _finish() {
    this.recording = false
    clearTimeout(this.maxTimer)
    const durationMs = Date.now() - this.startedAt
    const pcm = this.chunks
    this.chunks = []
    this._release()
    const blob = this._encodeWav(pcm, this.sampleRate)
    return { blob, durationMs }
  }

  _release() {
    try { this.processor?.disconnect() } catch { /* 已断开 */ }
    try { this.analyser?.disconnect() } catch { /* 已断开 */ }
    try { this.source?.disconnect() } catch { /* 已断开 */ }
    try { this.sink?.disconnect() } catch { /* 已断开 */ }
    this.stream?.getTracks().forEach((t) => t.stop())
    try { this.ctx?.close() } catch { /* 已关闭 */ }
    this.processor = null
    this.analyser = null
    this.source = null
    this.sink = null
    this.stream = null
    this.ctx = null
    this.levelBuf = null
  }

  /**
   * Float32 PCM 分片 → 16bit PCM WAV Blob。
   * 头部为标准 44 字节结构，与服务端 AsrService.parseWavDurationMs 的解析约定一致。
   */
  _encodeWav(chunks, sampleRate) {
    const totalSamples = chunks.reduce((n, c) => n + c.length, 0)
    const buffer = new ArrayBuffer(44 + totalSamples * 2)
    const view = new DataView(buffer)
    const writeStr = (offset, s) => {
      for (let i = 0; i < s.length; i++) view.setUint8(offset + i, s.charCodeAt(i))
    }
    writeStr(0, 'RIFF')
    view.setUint32(4, 36 + totalSamples * 2, true)
    writeStr(8, 'WAVE')
    writeStr(12, 'fmt ')
    view.setUint32(16, 16, true)          // fmt 块长度
    view.setUint16(20, 1, true)           // PCM
    view.setUint16(22, 1, true)           // 单声道
    view.setUint32(24, sampleRate, true)
    view.setUint32(28, sampleRate * 2, true) // byteRate = sampleRate * 2 字节
    view.setUint16(32, 2, true)           // 块对齐
    view.setUint16(34, 16, true)          // 位深
    writeStr(36, 'data')
    view.setUint32(40, totalSamples * 2, true)
    // 逐采样饱和截断：Float32 [-1,1] → Int16
    let offset = 44
    for (const chunk of chunks) {
      for (let i = 0; i < chunk.length; i++, offset += 2) {
        const s = Math.max(-1, Math.min(1, chunk[i]))
        view.setInt16(offset, s < 0 ? s * 0x8000 : s * 0x7fff, true)
      }
    }
    return new Blob([buffer], { type: 'audio/wav' })
  }
}

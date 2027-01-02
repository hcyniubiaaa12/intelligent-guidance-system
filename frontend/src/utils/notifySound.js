// 通知提示音合成播放（无外部音频依赖，支持试听与静默降级）。
let audioCtx = null

const PATTERNS = {
  default: { type: 'triangle', notes: [[659.25, 0, 0.14], [880, 0.11, 0.28]] },
  chime: { type: 'triangle', notes: [[587.33, 0, 0.18], [880, 0.12, 0.24], [1174.66, 0.24, 0.34]] },
  drop: { type: 'sine', notes: [[523.25, 0, 0.12], [783.99, 0.08, 0.22]] }
}

export function playNotifySound(kind) {
  if (!kind || kind === 'mute') return false
  const pattern = PATTERNS[kind] || PATTERNS.default
  const AudioContextCtor = typeof window !== 'undefined' && (window.AudioContext || window.webkitAudioContext)
  if (!AudioContextCtor) return false
  try {
    audioCtx ||= new AudioContextCtor()
    if (audioCtx.state === 'suspended') audioCtx.resume().catch(() => {})
    const now = audioCtx.currentTime
    for (const [freq, delay, dur] of pattern.notes) {
      const osc = audioCtx.createOscillator()
      const gain = audioCtx.createGain()
      osc.type = pattern.type
      osc.frequency.setValueAtTime(freq, now + delay)
      gain.gain.setValueAtTime(0.001, now + delay)
      gain.gain.exponentialRampToValueAtTime(0.14, now + delay + 0.02)
      gain.gain.exponentialRampToValueAtTime(0.001, now + delay + dur)
      osc.connect(gain)
      gain.connect(audioCtx.destination)
      osc.start(now + delay)
      osc.stop(now + delay + dur + 0.02)
    }
    return true
  } catch {
    return false
  }
}

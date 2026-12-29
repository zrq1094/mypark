<template>
  <video
    ref="video"
    autoplay
    muted
    playsinline
    disablepictureinpicture
    aria-label="车道实时视频"
  ></video>
  <div v-if="status" class="video-hint" role="status">
    <span>{{ status }}</span>
    <button v-if="failed" @dblclick.stop @click.stop="start">重试</button>
  </div>
  <span v-else class="transport">{{ protocol }}</span>
</template>

<script setup lang="ts">
const props = defineProps<{ url: string }>()
const video = ref<HTMLVideoElement>()
const protocol = ref('')
const status = ref('正在连接视频…')
const failed = ref(false)
type Source = { kind: 'WebRTC' | 'WS-FLV' | 'HTTP-FLV'; url: string }

// Parse only known media URLs. Never embed arbitrary pages or forward credentials to a different host.
function sources(raw: string): Source[] {
  let url = new URL(raw)
  if (url.hash.startsWith('#/play/share?')) {
    const target = new URL(new URLSearchParams(url.hash.split('?')[1]).get('url') || '')
    if (target.hostname !== url.hostname) return []
    url = target
  }
  if (url.username || url.password) return []
  if (['ws:', 'wss:', 'http:', 'https:'].includes(url.protocol) && /\.flv$/i.test(url.pathname))
    return [{ kind: url.protocol.startsWith('ws') ? 'WS-FLV' : 'HTTP-FLV', url: url.href }]
  if (!['http:', 'https:'].includes(url.protocol) || url.pathname !== '/index/api/webrtc') return []
  const q = url.searchParams
  if (q.get('type') !== 'play') return []
  const result: Source[] = [{ kind: 'WebRTC', url: url.href }]
  const app = q.get('app'),
    stream = q.get('stream')
  if (app && stream && [app, stream].every((s) => /^[A-Za-z0-9_-]+$/.test(s))) {
    url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:'
    url.pathname = '/' + app + '/' + stream + '.live.flv'
    for (const key of ['app', 'stream', 'type']) q.delete(key)
    url.hash = ''
    result.push({ kind: 'WS-FLV', url: url.href })
  }
  return result
}

let stop = () => {}
function start() {
  stop()
  const el = video.value
  if (!el) return
  failed.value = false
  let choices: Source[] = []
  try {
    choices = sources(props.url)
  } catch {
    /* invalid URL */
  }
  if (!choices.length) {
    status.value = '请配置 RTC 播放接口或 FLV 流地址'
    return
  }
  if (location.protocol === 'https:' && /^(ws|http):/.test(choices[0].url)) {
    status.value = '当前页面需要 HTTPS 或 WSS 视频地址'
    return
  }
  play(el, choices)
}

async function play(el: HTMLVideoElement, choices: Source[]) {
  const [source, ...fallback] = choices
  protocol.value = source.kind
  status.value = '正在连接 ' + source.kind + '…'
  const controller = new AbortController()
  const signal = controller.signal
  let dispose = () => {}
  let lastFrame = -1
  let lastChange = Date.now()
  let playing = false
  const advance = () => {
    if (signal.aborted) return
    stop()
    if (fallback.length) void play(el, fallback)
    else {
      failed.value = true
      status.value = '视频连接失败'
    }
  }
  // A connected peer may never receive a decodable frame. Detect both startup and later stalls.
  const monitor = window.setInterval(() => {
    const count = el.getVideoPlaybackQuality?.().totalVideoFrames || el.currentTime
    if (el.videoWidth && count > 0 && count !== lastFrame) {
      lastChange = Date.now()
      lastFrame = count
      playing = true
      status.value = ''
    } else if (
      !document.hidden &&
      Date.now() - lastChange > (playing ? 10000 : fallback.length ? 4500 : 10000)
    )
      advance()
  }, 350)
  stop = () => {
    if (signal.aborted) return
    controller.abort()
    clearInterval(monitor)
    dispose()
    el.pause()
    el.srcObject = null
    el.removeAttribute('src')
    el.load()
  }
  el.muted = true
  try {
    if (source.kind === 'WebRTC') {
      const peer = new RTCPeerConnection()
      dispose = () => {
        peer.ontrack = null
        peer.onconnectionstatechange = null
        peer.getReceivers().forEach((r) => r.track?.stop())
        peer.close()
      }
      peer.addTransceiver('video', { direction: 'recvonly' })
      peer.ontrack = ({ track }) => {
        if (signal.aborted || track.kind !== 'video') return
        el.srcObject = new MediaStream([track])
        void el.play().catch(advance)
      }
      peer.onconnectionstatechange = () => {
        if (peer.connectionState === 'failed') advance()
      }
      await peer.setLocalDescription(await peer.createOffer())
      const response = await fetch(source.url, {
        method: 'POST',
        headers: { 'Content-Type': 'text/plain' },
        body: peer.localDescription?.sdp,
        signal,
        credentials: 'omit',
        redirect: 'error',
        referrerPolicy: 'no-referrer'
      })
      if (!response.ok) return advance()
      const answer = await response.json()
      if (signal.aborted) return
      if (answer.code !== 0 || !answer.sdp) return advance()
      await peer.setRemoteDescription({ type: 'answer', sdp: answer.sdp })
    } else {
      const { default: mpegts } = await import('mpegts.js')
      if (signal.aborted) return
      if (!mpegts.isSupported()) return advance()
      const player = mpegts.createPlayer(
        { type: 'flv', isLive: true, url: source.url, hasAudio: false },
        { enableStashBuffer: false, liveBufferLatencyChasing: true, autoCleanupSourceBuffer: true }
      )
      dispose = () => player.destroy()
      player.on(mpegts.Events.ERROR, advance)
      player.attachMediaElement(el)
      player.load()
      await player.play()
    }
  } catch {
    advance()
  }
}
onMounted(start)
watch(() => props.url, start)
onBeforeUnmount(() => stop())
</script>

<style scoped>
video {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: contain;
  background: #06141f;
  pointer-events: none;
}
.video-hint {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  font-size: 12px;
  color: #d2e3ec;
}
.video-hint button {
  border: 1px solid #5ed6c7;
  border-radius: 4px;
  background: #12323e;
  color: white;
  padding: 3px 8px;
  cursor: pointer;
}
.transport {
  position: absolute;
  left: 9px;
  top: 39px;
  padding: 1px 5px;
  background: #06141fb0;
  color: #86fae5;
  font:
    11px/1.5 Consolas,
    monospace;
  border-radius: 3px;
}
@media (max-height: 820px) {
  .transport {
    top: 31px;
  }
}
</style>

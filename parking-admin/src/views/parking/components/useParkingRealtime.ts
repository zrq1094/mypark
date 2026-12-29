import { getAccessToken } from '@/utils/auth'

export function useParkingRealtime(projectId: Ref<number | undefined>, refresh: () => void | Promise<void>,
                                   laneId?: Ref<number | undefined>, debug = false) {
  let source: WebSocket | undefined
  let reconnect: ReturnType<typeof setTimeout> | undefined
  let fallback: ReturnType<typeof setInterval> | undefined
  let active = false
  let lastRefresh = 0
  let trailing: ReturnType<typeof setTimeout> | undefined
  const connected = ref(false)

  function refreshIfDue(force = false) {
    if (!active) return
    clearTimeout(trailing)
    const delay = 650 - (Date.now() - lastRefresh)
    if (!force && delay > 0) {
      trailing = setTimeout(() => refreshIfDue(true), delay)
      return
    }
    lastRefresh = Date.now()
    void Promise.resolve(refresh()).catch(() => {})
  }

  function close() {
    clearTimeout(reconnect)
    clearTimeout(trailing)
    if (source) {
      source.onclose = null
      source.close()
      source = undefined
    }
    connected.value = false
  }

  function open() {
    close()
    const project = projectId.value
    const token = getAccessToken()
    if (!active || !project || !token) return
    const url = new URL('/infra/ws', window.location.href)
    url.protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    url.searchParams.set('token', token)
    const socket = new WebSocket(url)
    source = socket
    socket.onopen = () => {
      socket.send(JSON.stringify({ type: 'parking-subscribe', content: JSON.stringify({ projectId: project, laneId: laneId?.value, debug }) }))
      refreshIfDue(true)
    }
    socket.onmessage = (event) => {
      try {
        const message = JSON.parse(event.data)
        if (message.type === 'parking-subscription') connected.value = JSON.parse(message.content).accepted === true
        if (message.type === 'parking-update' && connected.value) refreshIfDue()
      } catch { /* Framework heartbeat and unrelated messages carry no parking data. */ }
    }
    socket.onclose = () => {
      connected.value = false
      if (active && projectId.value === project) reconnect = setTimeout(open, 2500)
    }
  }

  function start() {
    if (active) return
    active = true
    open()
    fallback = setInterval(() => {
      if (source?.readyState === WebSocket.OPEN) source.send('ping')
      refreshIfDue(true)
    }, 12000)
  }

  function stop() {
    active = false
    clearInterval(fallback)
    close()
  }

  watch([projectId, () => laneId?.value], open, { flush: 'post' })
  onMounted(start)
  onActivated(start)
  onDeactivated(stop)
  onBeforeUnmount(stop)

  return { connected }
}

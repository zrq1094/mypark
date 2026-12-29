const defaults = () => ({
  Brand: 'SIMULATOR',
  Picture: 'none',
  Monitor: 'local',
  MonitorHost: '127.0.0.1',
  MonitorPort: 18762,
  Cameras: 100,
  Concurrent: 20,
  Rounds: 30,
  IntervalMS: 1000,
  ConnectRate: 100,
  Heartbeat: 30,
  Timeout: 5,
  Step: 0,
  Mode: 'gate',
  Target: 'local',
  Host: '127.0.0.1',
  Port: 1883,
  TLS: false,
})
const paths = {
  chip: 'M5 5h14v14H5zM9 9h6v6H9zM9 2v3m6-3v3M9 19v3m6-3v3M2 9h3m-3 6h3M19 9h3m-3 6h3',
  history: 'M3 11a9 9 0 1 1 2 7M3 4v7h7M12 7v5l3 2',
  help: 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0M9 9a3 3 0 1 1 4 3l-1 1v1m0 3h.01',
  power: 'M12 2v10M6 5a9 9 0 1 0 12 0',
  tune: 'M3 7h3m5 0h10M3 17h10m5 0h3M6 7a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0m7 10a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0',
  play: 'M6 4l13 8-13 8z',
  signal: 'M2 12h5l3-9 4 18 3-9h5',
  chart: 'M3 3v18h18M8 16v-4m5 4V7m5 9v-6',
  log: 'M3 5h18v14H3zM7 10l2 2-2 2m5 0h4',
  file: 'M5 3h9l5 5v13H5zM13 3v6h6m-10 4h6m-6 4h4',
}
const app = Vue.createApp({
  data: () => ({
    f: defaults(),
    brands: { SIMULATOR: '标准模拟相机', HX: '华夏 HX · 1.21', VZ: '臻识 VZ · 1.0', QY: '千熠 QY · 4.23' },
    pictures: { none: '不上传', small: '标清双图', hd: '高清双图', custom: '自选图片' },
    resourceLabels: { CPU: 'CPU 使用率', Memory: '内存使用率' },
    photoLabels: { FullImage: '全景图', PlateImage: '车牌小图' },
    photos: {},
    pair: '',
    checkResult: '',
    preview: null,
    checking: false,
    reading: 0,
    s: { State: '待启动' },
    selected: {},
    rows: [],
    panel: '',
    credentials: '',
    confirmEnv: false,
    connected: false,
    starting: false,
    exited: false,
    error: '',
    modes: { gate: '模拟通行', history: '历史识别补传', live: '实时车牌识别', heartbeat: '心跳上报' },
    tips: {
      gate: '等待开闸指令，再模拟回执和车辆通过。每台相机同时处理一辆车。',
      history: '识别时间往前推一小时，测试历史补传。仅统计 Broker 确认。',
      live: '上报实时车牌，可能触发通行业务。仅统计 Broker 确认，不发送执行回执。',
      heartbeat: '按轮发送心跳，额外的后台心跳单独统计。',
    },
    latency: { Avg: '平均', P95: 'P95', P99: 'P99', MaxMS: '最大' },
    targets: { local: '本机自测', external: '测试平台' },
    reg: {},
    registering: false,
    regStatus: '',
    abort: null,
    titles: { register: '批量建档', history: '历史报告', report: '压测报告', help: '使用说明' },
  }),
  watch: {
    'f.Picture'(v) {
      if (v !== 'custom') this.photos = {}
    },
    'f.Target'() {
      this.resetProbe()
    },
  },
  computed: {
    hostSample() {
      return this.s.ID ? this.s.Host : this.preview
    },
    monitorStatus() {
      if (!this.s.ID) return this.hostSample?.Valid ? '连接正常' : '任务开始后采样'
      if (!this.busy) return '采样结束 · ' + this.num(this.s.Readings) + ' 次'
      return this.s.Host?.Valid ? '每秒采样' : this.s.Missed ? '采集中断，正在重试' : '采样中…'
    },
    busy() {
      return !!this.s.Active
    },
    view() {
      return this.s.ID ? this.s : this.f
    },
    total() {
      let { Concurrent: c, Rounds: r, Step: a } = this.f,
        k = a ? Math.min(r, Math.floor(c / a)) : 0
      return (a * k * (k + 1)) / 2 + (r - k) * c
    },
    accountCount() {
      return this.credentials
        .trim()
        .split(/\r?\n/)
        .filter((x) => x.trim()).length
    },
    progress() {
      return Math.min(100, ((this.s.Sent - this.s.InFlight) * 100) / this.s.Total || 0)
    },
    fields() {
      let s = this.selected
      return Object.entries({
        任务状态: s.Paused ? '已暂停' : s.State,
        目标: this.targets[s.Target],
        场景: this.modes[s.Mode],
        设备协议: this.brands[s.Brand] || this.brands.SIMULATOR,
        抓拍模式: this.pictures[s.Picture] || '不上传',
        '图片确认数 (张)': this.num(s.Images),
        '图片原始大小 (MiB)': this.mib(s.ImageBytes),
        每次识别图片字节: s.ImageSize || 0,
        监控来源: this.source(s),
        ...(s.Monitor && s.Monitor !== 'off'
          ? {
              '有效采样 / 失败': this.num(s.Readings) + ' / ' + this.num(s.Missed),
              'CPU 平均 / 峰值': s.Readings ? this.pct(s.AvgCPU) + ' / ' + this.pct(s.PeakCPU) : '—',
              '内存平均 / 峰值': s.Readings ? this.pct(s.AvgMemory) + ' / ' + this.pct(s.PeakMemory) : '—',
              '主机内存 (GiB)': s.Host?.Valid ? (s.Host.TotalMB / 1024).toFixed(1) : '—',
            }
          : {}),
        相机数量: s.Cameras,
        设定并发: s.Concurrent,
        峰值在途: s.Peak,
        轮次: s.Round + ' / ' + s.Rounds,
        '轮间隔 (ms)': s.IntervalMS,
        '上线速率 (台/秒)': s.ConnectRate,
        递增量: s.Step,
        '心跳间隔 (秒)': s.Heartbeat,
        '单步超时 (秒)': s.Timeout,
        '任务时长 (秒)': this.ms((s.ElapsedMS ?? s.Seconds * 1000) / 1000),
        '同轮最大启动差 (ms)': this.ms(s.Spread),
        峰值在线: s.PeakOnline,
        意外掉线: s.Lost,
        计划请求: s.Total,
        实际发送: s.Sent,
        'Broker 已确认': s.Ack,
        请求完成: s.Done,
        请求失败: s.Failed,
        中断请求: s.Canceled,
        '完成率 (已发送)': s.Sent ? ((100 * s.Done) / s.Sent).toFixed(2) + '%' : '—',
        '后台心跳成功 / 失败': s.Beats + ' / ' + s.BeatErrors,
        ...Object.fromEntries(
          Object.entries(this.latency).map(([k, v]) => [
            '确认 ' + v + ' (ms)',
            s.Ack ? this.ms(s[k]) : '—',
          ]),
        ),
        ...(s.Mode === 'gate'
          ? {
              开闸指令: s.Gates,
              等待开闸超时: s.GateTimeouts,
              '开闸平均 (ms)': s.Gates ? this.ms(s.GateAvg) : '—',
              '开闸 P95 (ms)': s.Gates ? this.ms(s.GateP95) : '—',
              ...(this.isNative(s) ? { 开闸回执已发: s.NativeReplies } : { 通行已发: s.Passages }),
            }
          : {}),
        测试地址: s.Target === 'local' ? '本机' : s.Host + ':' + s.Port,
        说明: s.Note || '进行中',
      })
    },
  },
  mounted() {
    this.connect()
    new ResizeObserver(() => this.draw()).observe(this.$refs.plot)
    window.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') this.closePanel()
    })
  },
  methods: {
    isNative: (s) => !!s.Brand && s.Brand !== 'SIMULATOR',
    source: (s) =>
      s.Monitor === 'remote'
        ? '远程 · ' + s.MonitorHost + ':' + s.MonitorPort
        : s.Monitor === 'local'
          ? '压测机本机'
          : '未采集',
    pct: (n) => Number(n || 0).toFixed(1) + '%',
    mib: (n) => ((n || 0) / 1048576).toFixed(2),
    spark(key) {
      const points = (this.s.Samples || []).slice(-60)
      if (!points.length && this.hostSample?.Valid) points.push({ Host: this.hostSample })
      let path = '',
        pen = 'M'
      points.forEach((v, i) => {
        if (!v.Host?.Valid) {
          pen = 'M'
          return
        }
        let x = 2 + (i * 155) / Math.max(points.length - 1, 1),
          y = 48 - (42 * v.Host[key]) / 100
        path += pen + x + ' ' + y + 'l1 0'
        pen = 'L'
      })
      return path
    },
    resetProbe() {
      this.preview = null
      this.checkResult = ''
    },
    async probe() {
      this.checking = true
      this.checkResult = ''
      try {
        const r = await this.api('monitor', {
          Monitor: this.f.Monitor,
          MonitorHost: this.f.MonitorHost,
          MonitorPort: this.f.MonitorPort,
          Pair: this.pair,
        })
        this.preview = await r.json()
        this.checkResult =
          '采集正常 · CPU ' + this.pct(this.preview.CPU) + ' · 内存 ' + this.pct(this.preview.Memory)
      } catch (e) {
        this.preview = null
        this.checkResult = e.message
      } finally {
        this.checking = false
      }
    },
    changeBrand() {
      if (!this.isNative(this.f) && this.f.Picture === 'hd') this.f.Picture = 'small'
      this.credentials = ''
      this.confirmEnv = false
      this.error = ''
    },
    async chooseImage(e, key) {
      const file = e.target.files[0]
      delete this.photos[key]
      this.error = ''
      if (!file) return
      if (file.size > 2097152 || !['image/png', 'image/jpeg'].includes(file.type)) {
        this.error = '请选择 2 MiB 以内的 JPEG 或 PNG'
        e.target.value = ''
        return
      }
      this.reading++
      try {
        const raw = await new Promise((resolve, reject) => {
          const fr = new FileReader()
          fr.onload = () => resolve(fr.result)
          fr.onerror = reject
          fr.readAsDataURL(file)
        })
        if (e.target.files[0] === file && e.target.isConnected) this.photos[key] = raw.split(',')[1]
      } catch {
        this.error = '无法读取抓拍图'
      } finally {
        this.reading--
      }
    },
    num: (n) => (n || 0).toLocaleString('zh-CN'),
    ms: (n) => (n || 0).toFixed(3),
    date: (d) => new Date(d).toLocaleString('zh-CN', { hour12: false }),
    clock: (s) =>
      [Math.floor((s || 0) / 3600), Math.floor((s || 0) / 60) % 60, (s || 0) % 60]
        .map((n) => String(n).padStart(2, '0'))
        .join(':'),
    reset() {
      this.f = defaults()
      this.photos = {}
      this.pair = ''
      this.resetProbe()
      this.credentials = ''
      this.confirmEnv = false
      this.error = ''
    },
    connect() {
      if (this.exited) return
      const ws = new WebSocket('ws://' + location.host + '/ws')
      ws.onmessage = (e) => {
        const next = JSON.parse(e.data)
        if (next.Active && this.s.ID !== next.ID)
          for (const k in this.f)
            this.f[k] =
              (next.Target === 'local' && ['Host', 'Port'].includes(k)) ||
              (next.Monitor !== 'remote' && ['MonitorHost', 'MonitorPort'].includes(k))
                ? defaults()[k]
                : next[k]
        this.s = next
        this.connected = true
        this.draw()
      }
      ws.onclose = () => {
        this.connected = false
        setTimeout(() => this.connect(), 1200)
      }
    },
    async api(path, data) {
      this.error = ''
      const r = await fetch('/api/' + path, {
        method: 'POST',
        headers: { 'X-MR-Load': '1', 'Content-Type': 'application/json' },
        body: JSON.stringify(data),
      })
      if (!r.ok) throw new Error(await r.text())
      return r
    },
    closePanel() {
      if (!this.registering) {
        this.reg = {}
        this.panel = ''
      }
    },
    openRegister() {
      this.error = ''
      if (
        !this.confirmEnv ||
        !this.credentials ||
        this.accountCount < this.f.Cameras ||
        this.f.Cameras < 1
      ) {
        this.error = '请先导入足量的测试账号，并勾选隔离环境确认'
        return
      }
      this.reg = {
        Host: this.f.Host,
        Port: 48081,
        Tenant: 1,
        Project: null,
        Area: null,
        Token: '',
        HTTPS: false,
        Confirm: false,
      }
      this.regStatus = ''
      this.panel = 'register'
    },
    async register() {
      if (this.registering) return
      this.registering = true
      this.regStatus = '正在检查测试项目…'
      this.abort = new AbortController()
      try {
        const Serials = this.credentials
          .trim()
          .split(/\r?\n/)
          .map((x) => x.trim())
          .filter(Boolean)
          .slice(0, this.f.Cameras)
          .map((x) => x.split(/\s+/)[0])
        const response = await fetch('/api/register', {
          method: 'POST',
          headers: { 'X-MR-Load': '1', 'Content-Type': 'application/json' },
          body: JSON.stringify({ ...this.reg, Brand: this.f.Brand, Serials }),
          signal: this.abort.signal,
        })
        if (!response.ok) throw new Error(await response.text())
        const reader = response.body.pipeThrough(new TextDecoderStream()).getReader()
        let pending = '',
          finished = false
        while (true) {
          const { value, done } = await reader.read()
          if (done) break
          const lines = (pending + value).split('\n')
          pending = lines.pop()
          for (const line of lines) {
            const { count, message } = JSON.parse(line)
            this.regStatus = '已就绪 ' + count + ' / ' + Serials.length + ' 台　' + message
            finished = !!message
          }
        }
        if (!finished) throw new Error('连接中断，请重新核对档案')
      } catch (e) {
        this.regStatus = e.name === 'AbortError' ? '已停止，已创建的档案保留。' : e.message
      } finally {
        this.registering = false
        this.reg.Token = ''
        this.reg.Confirm = false
      }
    },
    async start() {
      if (Number(this.f.Concurrent) > Number(this.f.Cameras) && this.f.Mode === 'gate') {
        this.error = '通行场景每台相机同时只处理一辆车，请降低并发或增加相机'
        return
      }
      if (this.reading) {
        this.error = '正在读取图片'
        return
      }
      if (this.busy || this.starting) return
      this.starting = true
      try {
        const isExt = this.f.Target === 'external'
        this.checkResult = ''
        this.preview = null
        this.s = await (
          await this.api('start', {
            ...this.f,
            Confirm: this.confirmEnv,
            ...(this.f.Picture === 'custom' ? this.photos : {}),
            Pair: this.f.Monitor === 'remote' ? this.pair : '',
            Credentials: isExt ? this.credentials : '',
          })
        ).json()
        this.draw()
      } catch (e) {
        this.error = e.message
      } finally {
        this.starting = false
      }
    },
    async command(action) {
      try {
        await this.api(action + '?id=' + this.s.ID)
      } catch (e) {
        this.error = e.message
      }
    },
    async quit() {
      if (confirm('退出压测程序并关闭本机服务？'))
        try {
          await this.api('quit')
          this.exited = true
        } catch (e) {
          this.error = e.message
        }
    },
    async importFile(e) {
      const file = e.target.files[0]
      if (!file) return
      this.credentials = ''
      this.error = ''
      e.target.value = ''
      if (file.size > 4194304) {
        this.error = '账号文件不能超过 4 MB'
        return
      }
      try {
        this.credentials = await file.text()
      } catch {
        this.error = '无法读取文件'
      }
    },
    async accounts() {
      try {
        this.save(
          'bulk.txt',
          await (await this.api('accounts?count=' + this.f.Cameras + '&brand=' + this.f.Brand)).blob(),
        )
      } catch (e) {
        this.error = e.message
      }
    },
    async history() {
      try {
        this.rows = (await (await fetch('/api/history')).json()) || []
        this.panel = 'history'
      } catch {
        this.error = '无法读取历史报告'
      }
    },
    report(s) {
      this.selected = s
      this.panel = 'report'
    },
    save(name, blob) {
      const link = document.createElement('a')
      link.href = URL.createObjectURL(blob)
      link.download = name
      link.click()
      setTimeout(() => URL.revokeObjectURL(link.href), 30000)
    },
    csv() {
      const s = this.selected
      const rows = [
        ['任务编号', s.ID],
        ['开始时间', s.Started],
        ...this.fields,
        [],
        [
          '累计采样秒',
          '发送',
          '确认',
          '失败',
          '在线',
          '图片数',
          '图片字节',
          'CPU (%)',
          '内存 (%)',
          '已用 MiB',
          '总计 MiB',
        ],
        ...s.Samples.map((x) => [
          x.Second,
          x.Sent,
          x.Ack,
          x.Failed,
          x.Online,
          x.Images || 0,
          x.ImageBytes || 0,
          ...(x.Host?.Valid
            ? [x.Host.CPU.toFixed(2), x.Host.Memory.toFixed(2), x.Host.UsedMB, x.Host.TotalMB]
            : ['', '', '', '']),
        ]),
      ]
      this.save(
        s.ID + '.csv',
        new Blob(
          [
            '\ufeff' +
              rows
                .map((r) => r.map((x) => '"' + String(x).replaceAll('"', '""') + '"').join(','))
                .join('\r\n'),
          ],
          { type: 'text/csv' },
        ),
      )
    },
    html() {
      const s = this.selected
      const esc = (x) => String(x).replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')
      const doc =
        '<!doctype html><meta charset=utf-8><title>MR Parking 压测报告</title><style>body{margin:40px auto;width:88%;max-width:820px;color:#193457;font:15px/1.7 sans-serif}table{width:100%;border-collapse:collapse}td{border-bottom:1px solid #dde6f1;padding:5px}pre{white-space:pre-wrap}h2{color:#225cec}</style><h2>MR Parking · 摄像头压测报告</h2>' +
        esc(s.Started) +
        '　' +
        esc(s.ID) +
        '<p>本机自测仅反映发压机表现。Broker 确认不代表平台已入库。</p><table>' +
        this.fields.map(([k, v]) => '<tr><td>' + esc(k) + '</td><td>' + esc(v) + '</td></tr>').join('') +
        '</table><h3>最近日志</h3><pre>' +
        esc(s.Logs.join('\n')) +
        '</pre>'
      this.save(s.ID + '.html', new Blob([doc], { type: 'text/html' }))
    },
    draw() {
      const el = this.$refs.plot
      if (!el) return
      const d = devicePixelRatio || 1,
        w = el.clientWidth,
        h = el.clientHeight
      el.width = w * d
      el.height = h * d
      const ctx = el.getContext('2d')
      ctx.scale(d, d)
      const a = this.s.Samples || [],
        points = a
          .map((v, i) => {
            const prev = a[i - 1] || { Sent: 0, Ack: 0, Second: 0 },
              dt = Math.max(1, v.Second - prev.Second)
            return { t: v.Second, sent: (v.Sent - prev.Sent) / dt, ack: (v.Ack - prev.Ack) / dt }
          })
          .slice(-60)
      const yMax = Math.ceil(Math.max(4, ...points.flatMap((p) => [p.sent, p.ack])) / 4) * 4
      const step = this.s.ID ? Math.min(6, Math.max(1, Math.ceil(this.s.Seconds / 10))) : 6,
        span = 10 * step,
        end = Math.max(span, this.s.Seconds || 0),
        start = end - span
      const left = w < 500 ? 40 : 56,
        right = w - Math.max(20, w / (span * 2)),
        top = 26,
        bottom = h - 24
      const x = (t) => left + ((right - left) * (t - start)) / span,
        y = (v) => bottom - (v / yMax) * (bottom - top)
      ctx.fillStyle = '#74869f'
      ctx.font = '12px Consolas, sans-serif'
      ctx.fillText('条/秒', 1, 13)
      ctx.strokeStyle = '#e2e9f3'
      ctx.lineWidth = 1
      for (let i = 0; i <= 4; i++) {
        const v = (i * yMax) / 4
        ctx.textAlign = 'right'
        ctx.fillText(v, left - 9, y(v) + 4)
        ctx.beginPath()
        ctx.moveTo(left, y(v))
        ctx.lineTo(right, y(v))
        ctx.stroke()
      }
      ctx.textAlign = 'center'
      for (let i = start; i <= end; i += w < 500 ? step * 5 : step * 2) ctx.fillText(i + 's', x(i), h - 4)
      const bar = Math.max(2, (right - left) / (span * 1.5))
      ctx.fillStyle = '#83aaff'
      for (const p of points) ctx.fillRect(x(p.t) - bar / 2, y(p.sent), bar, bottom - y(p.sent))
      ctx.strokeStyle = '#009c86'
      ctx.lineWidth = 2
      ctx.beginPath()
      points.forEach((p) => ctx.lineTo(x(p.t), y(p.ack)))
      ctx.stroke()
      ctx.fillStyle = '#009c86'
      for (const p of points) {
        ctx.beginPath()
        ctx.arc(x(p.t), y(p.ack), 2.5, 0, Math.PI * 2)
        ctx.fill()
      }
    },
  },
})
app.component('icon', {
  props: ['name'],
  setup: () => ({ paths }),
  template:
    '<svg class="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path :d="paths[name]"/></svg>',
})
app.mount('#app')

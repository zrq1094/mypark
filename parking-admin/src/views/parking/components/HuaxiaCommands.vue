<template>
  <Dialog v-model="visible" title="更多设置" width="min(860px, 96vw)">
    <template #title>
      <div v-if="device" class="device-title">
        <strong>更多设置</strong>
        <span :title="device.name + ' · ' + device.code">{{ device.name }} · {{ device.code }}</span>
        <el-tag size="small" :type="state?.online ? 'success' : 'info'">{{ !state ? '读取中' : state.online ? '在线' : '不可用' }}</el-tag>
      </div>
    </template>
    <div v-if="device" class="camera-control">
      <nav aria-label="设备设置">
        <button v-for="tab in tabs" :key="tab.id" type="button" :aria-pressed="section === tab.id"
          @click="section = tab.id">{{ tab.label }}</button>
      </nav>
      <section v-show="section === 'camera'">
        <el-alert v-if="state && !state.online" type="warning" :closable="false" title="请检查设备、通道和 MQTT 连接，确认相机在线。" />
        <el-alert v-else-if="state && !state.verified" type="info" :closable="false" :title="verificationHint" />
        <div class="line">
          <b>相机信息</b>
          <el-button :disabled="blocked" @click="send('VERSION')">{{ verifyLabel }}</el-button>
          <span>{{ state?.version }}</span>
        </div>
        <div class="line">
          <b>识别测试</b>
          <el-button :disabled="controlBlocked || !canTrigger" @click="send('TRIGGER')">软触发</el-button>
          <span>触发一次识别，结果请查看运营报表中的识别记录。</span>
        </div>
        <div class="line">
          <b>IO 开闸控制</b>
          <el-button type="primary" :disabled="controlBlocked || !canGate" @click="send('OPEN')">开闸</el-button>
          <el-button type="danger" plain :disabled="controlBlocked || !canGate" @click="send('CLOSE')">关闸</el-button>
          <span v-if="!canGate">当前账号无开关闸权限</span>
          <span v-else>{{ device.brand === 'QY' ? 'IO1 开关闸（on / off）' : device.brand === 'VZ' ? '输出 0 开闸，输出 1 关闸，脉冲 500 ms' : 'IO1 开闸，IO2 关闸' }}</span>
        </div>
        <div v-if="device.brand === 'HX'" class="line">
          <b>车队模式</b>
          <el-button :disabled="controlBlocked || !canGate" @click="send('FLEET_ON')">开启</el-button>
          <el-button :disabled="blocked || !canGate" @click="send('FLEET_OFF')">取消车队模式</el-button>
          <el-button :disabled="blocked" @click="send('FLEET_STATUS')">查询状态</el-button>
        </div>
        <div v-if="device.boardType !== 'S100' && device.boardType !== 'FK'" class="line">
          <b>板卡</b><span>未配置。请在设备编辑中选择「S100 控制卡」或「方控」以设置屏显、语音和下载车道二维码。</span>
        </div>
      </section>
      <CameraLed v-if="visible && device.id && hasBoard" :key="device.id + (device.boardType || '')"
        :section="section" :fang-kong="device.boardType === 'FK'" :device-id="device.id" :name="device.name"
        :editable="canTrigger" :blocked="busy || !state?.online || !state?.verified || !!state?.records.some(r => r.action === 'LED' && pending(r.status))"
        @sent="load" />
      <section v-show="section === 'history'">
        <div class="heading"><strong>最近下行记录</strong><el-button link type="primary" @click="load">刷新</el-button></div>
        <el-table :data="state?.records || []" max-height="min(340px, 54vh)" empty-text="暂无下行记录">
          <el-table-column label="下发时间" width="165"><template #default="{row}">{{ eventTime(row.createdAt) }}</template></el-table-column>
          <el-table-column label="操作" min-width="115"><template #default="{row}">{{ row.action === 'VERSION' ? verifyLabel : row.adjustmentLabel || row.qrLabel || names[row.action as Action] }}</template></el-table-column>
          <el-table-column label="状态" width="114"><template #default="{row}">
            <el-tag :type="row.status === 'EXECUTED' ? 'success' : pending(row.status) ? 'info' : 'warning'">{{ status[row.status] || row.status }}</el-tag>
          </template></el-table-column>
          <el-table-column label="相机反馈" min-width="160"><template #default="{row}">{{ row.status === 'TIMEOUT' ? '未收到相机应答' : row.result || '—' }}
            <el-button v-if="(row.captureImageId || row.captureExternal) && checkPermi(['parking:passage:query'])"
              link type="primary" @click="showCapture(row)">查看抓拍</el-button></template></el-table-column>
        </el-table>
      </section>
      <el-image-viewer v-if="captureUrl" :url-list="[captureUrl]" teleported @close="clearCapture" />
    </div>
  </Dialog>
</template>
<script setup lang="ts">
import CameraLed from './CameraLed.vue'
import request from '@/config/axios'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { CatalogItem } from '@/api/parking/catalog'
import { eventTime } from '@/api/parking/devices'
import { checkPermi } from '@/utils/permission'

const names = { LIST_ADD: '白名单下载', LIST_DELETE: '按车牌删除名单', LIST_CLEAR: '清空全部名单',
  LED: 'LED 屏显与语音', OPEN: '开闸', CLOSE: '关闸', TRIGGER: '软触发', FLEET_ON: '开启车队模式',
  FLEET_OFF: '取消车队模式', VERSION: '取版本信息', FLEET_STATUS: '查询车队状态' }
type Action = keyof typeof names
type State = { online: boolean; verified: boolean; version?: string;
  records: { action: Action; status: string; result?: string; createdAt: string | number }[] }
const status: Record<string,string> = { CREATED: '待发送', PUBLISHED: '等待回执', EXECUTED: '相机已应答',
  FAILED: '指令失败', EXPIRED: '已过期', TIMEOUT: '应答超时', CANCELLED: '已取消' }
const visible = ref(false)
const device = ref<CatalogItem>()
const section = ref('camera')
const hasBoard = computed(() => ['S100', 'FK'].includes(device.value?.boardType || ''))
const tabs = computed(() => [
  { id: 'camera', label: '相机控制' },
  ...(hasBoard.value ? [{ id: 'display', label: '屏显与语音' }] : []),
  ...(device.value?.boardType === 'S100' ? [{ id: 'levels', label: '亮度与音量' }] : []),
  { id: 'history', label: '下行记录' }
])
const captureUrl = ref('')
function clearCapture() {
  if (captureUrl.value) URL.revokeObjectURL(captureUrl.value)
  captureUrl.value = ''
}
watch(visible, clearCapture)
onBeforeUnmount(clearCapture)
async function showCapture(row: { commandId: string; captureImageId?: number }) {
  const target = device.value
  const projectId = target?.projectId ?? target?.ownerProjectId
  if (!projectId) return ElMessage.warning('缺少所属项目')
  const blob = await request.download<Blob>(row.captureImageId
    ? { url: '/parking/image/get', params: { projectId, id: row.captureImageId } }
    : { url: '/parking/oss/gate-picture', params: { projectId, commandId: row.commandId } })
  if (!visible.value || device.value !== target) return
  if (!blob.type.startsWith('image/')) return ElMessage.warning('暂时无法读取抓拍')
  clearCapture()
  captureUrl.value = URL.createObjectURL(blob)
}
const verifyLabel = computed(() => device.value?.brand === 'QY' ? '查询道闸状态并验证通信' : device.value?.brand === 'VZ' ? '校验相机时间' : '取版本信息')
const state = ref<State>()
const busy = ref(false)
const canGate = checkPermi(['parking:gate:open'])
const canTrigger = checkPermi(['parking:device:update'])
const pending = (s: string) => ['CREATED','PUBLISHED','ACKNOWLEDGED'].includes(s)
const blocked = computed(() => busy.value || !state.value?.online || state.value.records.some(r => r.action !== 'LED' && pending(r.status)))
const verificationHint = computed(() => {
  if (device.value?.brand !== 'QY') return '首次操作请先请求相机信息，确认相机能应答后再进行控制。'
  const last = state.value?.records.find(row => row.action === 'VERSION')
  if (last && pending(last.status)) return '正在等待芊熠相机返回道闸状态，验证通过后可操作。'
  const prefix = last ? '上次验证' + (status[last.status] || last.status) + '。' : ''
  return prefix + '开闸、关闸暂不可用。请先点击「查询道闸状态并验证通信」。'
})
const controlBlocked = computed(() => blocked.value || !state.value?.verified)
let timer: ReturnType<typeof setTimeout> | undefined
let revision = 0
function stop() {
  ++revision
  clearTimeout(timer)
}
watch(visible, v => { if (!v) stop() })
onBeforeUnmount(stop)
onDeactivated(() => { visible.value = false; stop() })
async function load() {
  stop()
  const current = revision
  if (!visible.value || !device.value) return
  const data = await request.get<State>({ url: '/parking/device/hx/state', params: { deviceId: device.value.id } })
  if (current !== revision) return
  state.value = data
  timer = setTimeout(load, data.records.some(r => pending(r.status)) ? 800 : 10000)
}
function open(row: CatalogItem) {
  section.value = 'camera'
  device.value = row
  state.value = undefined
  visible.value = true
  void load()
}
async function send(action: Action) {
  const target = device.value
  if (blocked.value || !target) return
  busy.value = true
  try {
    const closing = action === 'CLOSE'
    let reason = action === 'VERSION' ? verifyLabel.value : names[action]
    if (closing) {
      const hint = '请确认关闸接线正确，闸下无人无车。'
      const answer = await ElMessageBox.prompt(target.name + '（' + target.code + '）' + hint + '仅在现场已联调、确认安全后操作。',
        names[action], { type: 'warning', inputPlaceholder: '请填写操作原因', inputPattern: /^.{1,120}$/,
          inputValidator: v => !!v?.trim(), inputErrorMessage: '请填写 1 至 120 字的原因', confirmButtonText: '确认' + names[action], cancelButtonText: '返回' }).catch(() => null)
      if (!answer || !visible.value || target !== device.value) return
      reason = answer.value.trim()
    }
    await request.post({ url: '/parking/device/hx/send', data: { deviceId: target.id, action, reason, confirmed: closing } })
  } finally {
    busy.value = false
    if (visible.value) await load()
  }
}
defineExpose({ open })
</script>
<style scoped>
.device-title { display: flex; align-items: center; gap: 12px; min-width: 0; }
.device-title strong { flex: none; }
.device-title span:first-of-type { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; font-size: 14px; color: var(--el-text-color-regular); }
nav { display: flex; gap: 4px; padding: 4px; margin-bottom: 14px; background: var(--el-fill-color-light); border-radius: 6px; }
nav button { flex: 1; border: 0; background: transparent; padding: 8px 2px; color: var(--el-text-color-regular); font: inherit; cursor: pointer; border-radius: 4px; }
nav button:hover, nav button[aria-pressed=true] { color: var(--el-color-primary); }
nav button[aria-pressed=true] { background: var(--el-bg-color); font-weight: 600; box-shadow: var(--el-box-shadow-lighter); }
@media (max-width: 480px) { nav { display: grid; grid-template-columns: repeat(2, 1fr); } }
.heading, .line { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.heading { margin: 6px 0 14px; }
.line span { color: var(--el-text-color-secondary); font-size: 13px; }
.line { padding: 12px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.line b { width: 96px; }
.line span { flex: 1 1 200px; overflow-wrap: anywhere; }
.line:last-child { border: 0; }
.line .el-button { margin-left: 0; }

</style>

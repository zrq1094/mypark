<template>
  <div ref="controls" class="gate-controls" :title="blocked" @click.stop @dblclick.stop>
    <button
      v-for="key in buttons"
      :key="key"
      type="button"
      :disabled="(!!blocked && blocked !== offlineText) || !!permissionHint(key) || busy"
      :title="blocked || permissionHint(key) || labels[key]"
      :class="key"
      @click="prepare(key)"
      >{{ key === 'FLEET_ON' ? '常开' : labels[key] }}</button
    >
    <button type="button" class="manual" :disabled="!!manualHint || busy"
      :title="manualHint || manualTitle" @click="prepareManual">{{ manualTitle }}</button>
    <el-dialog v-model="manualVisible" append-to-body width="min(440px, 95vw)"
      :close-on-click-modal="false" :title="manualTitle">
      <strong>{{ lot }} / {{ lane.name }}</strong>
      <el-form label-width="80px" style="margin-top: 20px" @submit.prevent>
        <el-form-item label="车牌号" required>
          <PlateInput v-model="plateNo" maxlength="24" placeholder="请输入车牌号" clearable />
          <div v-if="lane.direction === 'EXIT'" class="plate-hints" aria-live="polite">
            <span>{{ plateHint }}</span>
            <button v-for="plate in suggestions" :key="plate" type="button" class="plate-match"
              @click="choosePlate(plate)">{{ plate }}</button>
          </div>
        </el-form-item>
        <el-form-item label="车辆类型" required>
          <el-select v-model="vehicleType" style="width: 100%">
            <el-option label="按车牌自动匹配" value="AUTO" />
            <el-option label="临时车" value="TEMPORARY" />
            <el-option label="月租车" value="MONTHLY" />
            <el-option label="免费车" value="FREE" />
          </el-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="remark" type="textarea" :rows="2" maxlength="120" show-word-limit placeholder="选填" />
        </el-form-item>
      </el-form>
      <p v-if="lane.direction === 'ENTRY'">核验车辆后提交入场，重复车牌以本次入场为准。请确认现场安全。</p>
      <p v-else>按相机识别流程核验车辆和费用，符合条件将开闸。请确认现场安全。</p>
      <template #footer>
        <el-button @click="manualVisible = false">取消</el-button>
        <el-button type="primary" :loading="busy" :disabled="!!manualHint || !validPlate"
          @click="submitPlate">{{ lane.direction === 'EXIT' ? '核对收费' : '提交入场' }}</el-button>
      </template>
    </el-dialog>
    <el-dialog
      v-model="visible"
      append-to-body
      width="min(420px, 95vw)"
      :close-on-click-modal="false"
      :title="fleet ? '常开设置' : labels[action]"
    >
      <strong>{{ lot }} / {{ lane.name }} · 设备 {{ lane.deviceId }}</strong>
      <div v-if="fleet">
        <el-radio-group v-model="action">
          <el-radio-button value="FLEET_ON">开启常开</el-radio-button>
          <el-radio-button value="FLEET_OFF">解除常开</el-radio-button>
        </el-radio-group>
      </div>
      <p v-if="action === 'FLEET_OFF' && lane.brand === 'QY'">解除常开后，如需立即落杆，请确认闸下安全后点击关闸。</p>
      <p v-else>{{ hint[action] }}</p>
      <template #footer>
        <el-button @click="visible = false">取消</el-button>
        <el-button
          :type="action === 'CLOSE' ? 'danger' : 'primary'"
          :disabled="!!blocked || busy"
          @click="send"
          >确认{{ labels[action] }}</el-button
        >
      </template>
    </el-dialog>
  </div>
</template>
<script setup lang="ts">
import PlateInput from '@/components/PlateInput/index.vue'
import request from '@/config/axios'
import { ElMessage } from 'element-plus'
import type { WorkbenchLane } from '@/api/parking/operations'
import { checkPermi } from '@/utils/permission'

const emit = defineEmits<{ charge: [laneId: number]; refresh: [] }>()
const props = defineProps<{ province?: string; projectId: number; lot: string; lane: WorkbenchLane }>()
const labels = {
  OPEN: '开闸',
  CLOSE: '关闸',
  FLEET_ON: '开启常开',
  FLEET_OFF: '解除常开',
  TRIGGER: '手动触发'
}
const hint = {
  TRIGGER: '将向相机发送一次软触发，请求车牌识别。识别结果由相机另行上报。',
  OPEN: '将直接开闸，不会结清订单。请核实车辆和放行条件。',
  CLOSE: '请确认闸杆下方无人、无车，确保可以安全落杆。',
  FLEET_ON: '将保持道闸开启，车辆可连续通行。结束后请在此解除常开。',
  FLEET_OFF: '将退出车队模式，可能落杆。请确认闸下无人无车。'
}
type Action = keyof typeof labels
type State = {
  online: boolean
  verified: boolean
  records: { commandId: string; status: string }[]
}
const buttons = computed<Action[]>(() => props.lane.brand === 'VZ' ? ['OPEN', 'CLOSE', 'TRIGGER'] : ['OPEN', 'CLOSE', 'FLEET_ON', 'TRIGGER'])
const action = ref<Action>('OPEN')
const fleet = computed(() => action.value.startsWith('FLEET'))
const visible = ref(false)
const busy = ref(false)
const offlineText = '设备已离线'
const blocked = computed(() => {
  if (!props.lane.deviceId) return '未绑定相机'
  if (props.lane.brand !== 'HX' && props.lane.brand !== 'VZ' && props.lane.brand !== 'QY') return '仅支持华夏、臻识和芊熠 MQTT 相机'
  if (!checkPermi(['parking:device:query'])) return '缺少设备查询权限'
  return props.lane.online ? '' : offlineText
})
watch(blocked, (value) => {
  if (value) visible.value = false
  if (value === offlineText && !busy.value) ElMessage.error(offlineText)
})
function permissionHint(key: Action) {
  if (key === 'TRIGGER') return checkPermi(['parking:device:update']) ? '' : '缺少设备编辑权限'
  return checkPermi(['parking:gate:open']) ? '' : '缺少道闸操作权限'
}
const manualTitle = computed(() => props.lane.direction === 'ENTRY' ? '手动入场' : '手动出场')
const manualHint = computed(() => blocked.value || permissionHint('OPEN'))
const manualVisible = ref(false)
const plateNo = ref('')
const vehicleType = ref('AUTO')
const remark = ref('')
const suggestions = ref<string[]>([])
const plateHint = ref('')
const chosen = ref('')
function choosePlate(plate: string) {
  chosen.value = plate
  plateNo.value = plate
}
watch([manualVisible, plateNo, chosen, () => props.projectId, () => props.lane.direction],
  ([visible, value, selected, projectId, direction], _, onCleanup) => {
    suggestions.value = []
    if (!visible || direction !== 'EXIT') return
    const keyword = value.trim().toUpperCase()
    if (selected && selected === value) {
      plateHint.value = '已选择在场车辆'
      return
    }
    if (selected) chosen.value = ''
    if (keyword.length < 2) {
      plateHint.value = '输入车牌任意两位，自动查找本车场在场车辆'
      return
    }
    plateHint.value = '正在查找在场车辆…'
    let stale = false
    const timer = window.setTimeout(async () => {
      try {
        const plates = await request.get<string[]>({
          url: '/parking/session/in-park/plates', params: { projectId, keyword }
        })
        if (stale) return
        suggestions.value = plates
        plateHint.value = plates.length ? '在场车辆，点击填入' : '未匹配到在场车辆'
      } catch {
        if (!stale) plateHint.value = '查询失败，可继续手动输入车牌'
      }
    }, 250)
    onCleanup(() => { stale = true; window.clearTimeout(timer) })
  }, { immediate: true })

const validPlate = computed(() => /^[\p{L}\p{N}-]{2,24}$/u.test(plateNo.value.trim()))
watch([manualHint, manualTitle], () => { manualVisible.value = false })

function prepareManual() {
  if (manualHint.value || busy.value) return
  chosen.value = ''
  plateNo.value = props.province || ''
  vehicleType.value = 'AUTO'
  remark.value = ''
  manualVisible.value = true
}

const decisions: Record<string, string> = {
  PAYMENT_REQUIRED: '请先完成缴费', NO_ENTRY: '没有有效入场记录', NO_RECENT_EXIT: '没有近期出场记录',
  BLACKLIST: '黑名单车辆', LANE_DENIED: '当前车道禁止通行', INNER_ACTIVE: '车辆尚未离开内场', DUPLICATE_ENTRY: '临时车已在场，禁止重复入场',
  PARK_FULL: '车位已满', NO_FEE_RULE: '未配置适用收费规则', GATE_UNAVAILABLE: '开闸指令未生成，请检查设备状态',
  INVALID_TIME: '入场时间异常', MANUAL_REQUIRED: '等待人工确认'
}

async function submitPlate() {
  if (!manualVisible.value || busy.value || !validPlate.value || manualHint.value) return
  const { laneId, deviceId, direction } = props.lane
  const plate = plateNo.value.trim().toUpperCase()
  busy.value = true
  try {
    const form = { projectId: props.projectId, laneId, deviceId, direction, plateNo: plate,
      vehicleType: vehicleType.value, remark: remark.value.trim() }
    const result = await request.post<string>({
      url: '/parking/lane/gate/manual-plate', data: form
    })
    manualVisible.value = false
    if (result === 'PAYMENT_REQUIRED') {
      emit('charge', laneId)
      return
    }
    if (['MANUAL_REQUIRED', 'PENDING_ENTRY'].includes(result)) {
      emit('refresh')
      if (result === 'PENDING_ENTRY') ElMessage.success(plate + ' 已提交自动放行')
      return
    }
    if (result === 'PENDING_EXIT') {
      ElMessage.success(plate + ' 已提交出场放行')
    } else {
      ElMessage.warning(plate + ' · ' + (decisions[result] || '请查看识别记录确认放行结果'))
    }
  } finally {
    busy.value = false
  }
}

function prepare(key: Action) {
  if (blocked.value === offlineText) {
    ElMessage.error(offlineText)
    return
  }
  if (blocked.value || permissionHint(key) || busy.value) return
  action.value = key
  visible.value = true
}
let disposed = false
onBeforeUnmount(() => {
  disposed = true
})
const controls = ref<HTMLElement>()
let lastFrameCommand = ''
watch(() => props.lane.frameCommandId, async command => {
  if (!command || command === lastFrameCommand || !checkPermi(['parking:gate:open'])) return
  lastFrameCommand = command
  await nextTick()
  if (disposed || command !== props.lane.frameCommandId) return
  await saveFrame(props.projectId, command)
  if (!disposed) emit('refresh')
}, { immediate: true, flush: 'post' })

async function saveFrame(projectId: number, commandId: string) {
  try {
    const video = controls.value?.closest('.cell')?.querySelector('video')
    if (!video || video.readyState < 2 || video.paused || !video.videoWidth) throw new Error()
    const canvas = document.createElement('canvas')
    const scale = Math.min(1, 1920 / video.videoWidth, 1080 / video.videoHeight)
    canvas.width = Math.round(video.videoWidth * scale)
    canvas.height = Math.round(video.videoHeight * scale)
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error()
    ctx.drawImage(video, 0, 0, canvas.width, canvas.height)
    const image = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/jpeg', 0.85))
    if (!image) throw new Error()
    const data = new FormData()
    data.append('file', image, 'gate.jpg')
    data.append('projectId', String(projectId))
    data.append('commandId', commandId)
    await request.upload({ url: '/parking/image/gate-frame', data, silent: true })
  } catch {
    if (!disposed) ElMessage.warning('未保存抓拍，请检查实时视频和网络')
  }
}

const isOffline = () => blocked.value === offlineText
async function send() {
  if (!visible.value || busy.value || blocked.value) return
  const { deviceId, laneId } = props.lane
  const projectId = props.projectId
  const key = action.value
  const state = () => request.get<State>({ silent: true, url: '/parking/device/hx/state', params: { deviceId } })
  visible.value = false
  busy.value = true
  try {
    const current = await state()
    if (disposed || permissionHint(key)) return
    if (!current.online || isOffline()) return ElMessage.error(offlineText)
    if (blocked.value) return
    if (!current.verified && key !== 'FLEET_OFF')
      return ElMessage.warning('请先在设备管理中验证相机通信')
    const commandId = await request.post<string>({
      silent: true,
      url: '/parking/device/hx/lane-control',
      data: {
        projectId,
        laneId,
        deviceId,
        action: key,
        confirmed: key === 'CLOSE',
        reason: '收费工作台·' + labels[key]
      }
    })
    for (let i = 0; i < 8; i++) {
      await new Promise((resolve) => setTimeout(resolve, 800))
      if (disposed) return
      const latest = await state()
      if (!latest.online || isOffline()) return ElMessage.error(offlineText)
      const record = latest.records.find((r) => r.commandId === commandId)
      if (!record || ['CREATED', 'PUBLISHED', 'ACKNOWLEDGED'].includes(record.status)) continue
      if (record.status === 'EXECUTED') {
        if (key === 'OPEN') {
          emit('refresh')
          if (props.lane.brand !== 'HX') void saveFrame(projectId, commandId).then(() => { if (!disposed) emit('refresh') })
        }
        return ElMessage.success(labels[key] + '成功')
      }
      return ElMessage.error(labels[key] + '失败')
    }
    ElMessage.error(labels[key] + '失败')
  } catch (error) {
    const offline = isOffline() || (error instanceof Error && error.message.includes('离线'))
    ElMessage.error(offline ? offlineText : labels[key] + '失败')
  } finally {
    busy.value = false
  }
}
</script>
<style scoped>
.gate-controls {
  position: absolute;
  bottom: calc(100% - 20px);
  left: 50%;
  transform: translateX(-50%);
  display: flex;
  gap: 8px;
  padding: 5px;
  border-radius: 10px;
  background: #061420ba;
}
button {
  cursor: pointer;
  font:
    600 16px/38px 'Microsoft YaHei',
    sans-serif;
  color: white;
  padding: 0 clamp(3px, calc(10cqw - 30px), 22px);
  border: 1px solid #ffffff40;
  border-radius: 6px;
  background: #1768dc;
}
.plate-hints {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 6px;
  margin-top: 6px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 22px;
}
button.plate-match {
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  border: 1px solid var(--el-color-primary-light-7);
  font: 600 14px/26px 'Microsoft YaHei', sans-serif;
  padding: 0 8px;
}
.OPEN {
  background: #078541;
}
.CLOSE {
  background: #d72e36;
}
.TRIGGER {
  background: #7042bd;
}
button:disabled {
  cursor: not-allowed;
  opacity: 0.55;
  filter: saturate(0.5);
}
button:enabled:hover {
  filter: brightness(1.12);
  border-color: white;
}
.el-radio-group {
  margin-top: 15px;
}
.manual {
  background: #007b80;
}
@container (max-width: 355px) {
  .gate-controls {
    padding: 3px;
    gap: 5px;
  }
  button {
    padding: 0 clamp(2px, calc(10cqw - 24px), 12px);
    font-size: 14px;
    line-height: 30px;
  }
}
@container (max-width: 260px) {
  .gate-controls {
    width: 100%;
    flex-wrap: wrap;
    justify-content: center;
  }
  button {
    font-size: 12px;
  }
}
</style>

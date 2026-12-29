<template>
  <section class="mqtt">
    <header>
      <h1>MQTT 调试中心</h1>
      <el-button :type="paused ? 'primary' : 'default'" @click="toggle">{{ paused ? '恢复刷新' : '暂停刷新' }}</el-button>
    </header>
    <div class="mqtt-columns">
      <ContentWrap class="device-picker">
        <h2>设备</h2>
        <ProjectSelect v-model="projectId" :projects="projects" placeholder="选择停车场" class="w-full" @change="loadTree" />
        <el-tree :data="tree" :props="{ label: 'label', children: 'children' }" node-key="key"
          default-expand-all highlight-current :expand-on-click-node="false" empty-text="当前项目暂无设备"
          @node-click="selectDevice" />
      </ContentWrap>
      <ContentWrap class="mqtt-content">
        <el-empty v-if="!selected" description="选择设备查看 MQTT 消息和指令" />
        <template v-else>
          <div class="device-summary">
            <div>
              <h2>{{ selected.name }}</h2>
              <p>{{ selected.code }} · {{ selected.brand }} · 最近心跳 {{ eventTime(selected.lastHeartbeat) }}</p>
            </div>
            <el-tag :type="selected.online ? 'success' : 'danger'">{{ selected.online ? '在线' : '离线' }}</el-tag>
          </div>
          <div v-if="selected.brand === 'SIMULATOR'" class="command-actions">
            <el-button v-if="canOpen" type="warning" plain :disabled="!selected.online" @click="prepare('OPEN_GATE')">模拟开闸</el-button>
            <template v-if="canDebug">
              <el-button :disabled="!selected.online" @click="prepare('CAPTURE')">模拟抓拍</el-button>
              <el-button :disabled="!selected.online" @click="prepare('VOICE')">测试语音</el-button>
              <el-button :disabled="!selected.online" @click="prepare('LED_DISPLAY')">测试 LED</el-button>
            </template>
          </div>
          <el-tabs>
            <el-tab-pane label="通信日志">
              <el-form inline @submit.prevent="search">
                <el-form-item label="类型">
                  <el-select v-model="filters.type" clearable placeholder="全部消息" class="w-195px">
                    <el-option v-for="type in types" :key="type" :label="type" :value="type" />
                  </el-select>
                </el-form-item>
                <el-form-item label="车牌">
                  <PlateInput v-model="filters.plate" clearable maxlength="24" placeholder="搜索车牌" class="w-150px" />
                </el-form-item>
                <el-button native-type="submit">查询</el-button>
              </el-form>
              <el-table :data="messages" row-key="id" empty-text="暂无通信消息">
                <el-table-column label="时间" width="135"><template #default="{ row }">{{ eventTime(row.recordedAt) }}</template></el-table-column>
                <el-table-column prop="direction" label="方向" width="60" />
                <el-table-column prop="eventType" label="类型" min-width="120" show-overflow-tooltip />
                <el-table-column prop="topic" label="Topic" min-width="145" show-overflow-tooltip />
                <el-table-column prop="qos" label="QoS" width="60" />
                <el-table-column prop="result" label="结果" min-width="90" />
                <el-table-column label="报文" width="68">
                  <template #default="{ row }"><el-button link type="primary" @click="detail = row">查看</el-button></template>
                </el-table-column>
              </el-table>
              <Pagination v-model:page="filters.pageNo" v-model:limit="filters.pageSize" :total="total" @pagination="refresh" />
            </el-tab-pane>
            <el-tab-pane label="指令记录">
              <el-table :data="commands" empty-text="暂无指令">
                <el-table-column prop="commandType" label="指令" min-width="100" />
                <el-table-column prop="status" label="状态" min-width="100" />
                <el-table-column prop="reason" label="操作原因" min-width="112" />
                <el-table-column label="发送时间" width="165"><template #default="{ row }">{{ eventTime(row.createdAt) }}</template></el-table-column>
                <el-table-column label="响应" width="90"><template #default="{ row }">{{ row.responseMillis == null ? '—' : Math.max(0, row.responseMillis) + ' ms' }}</template></el-table-column>
                <el-table-column label="环境" width="76"><template #default="{ row }">{{ row.simulated ? '模拟' : '现场' }}</template></el-table-column>
              </el-table>
            </el-tab-pane>
            <el-tab-pane label="上下线记录">
              <el-table :data="presence" empty-text="暂无上下线记录">
                <el-table-column label="状态" width="100"><template #default="{ row }">{{ row.online ? '在线' : '离线' }}</template></el-table-column>
                <el-table-column prop="reason" label="原因" min-width="150" />
                <el-table-column label="时间" width="180"><template #default="{ row }">{{ eventTime(row.occurredAt) }}</template></el-table-column>
              </el-table>
            </el-tab-pane>
          </el-tabs>
        </template>
      </ContentWrap>
    </div>

    <Dialog :model-value="Boolean(detail)" title="MQTT 报文" width="660px" @update:model-value="detail = undefined">
      <el-tabs>
        <el-tab-pane label="脱敏原始报文"><pre>{{ format(detail?.rawPayload) }}</pre></el-tab-pane>
        <el-tab-pane label="标准化报文"><pre>{{ format(detail?.normalizedPayload) }}</pre></el-tab-pane>
      </el-tabs>
    </Dialog>

    <Dialog v-model="commandOpen" title="发送虚拟调试指令" width="500px">
      <el-form label-width="90px">
        <el-form-item label="操作原因"><el-input v-model="command.reason" maxlength="120" show-word-limit /></el-form-item>
        <el-form-item v-if="['VOICE','LED_DISPLAY'].includes(command.type)" label="内容"><el-input v-model="command.text" maxlength="120" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="commandOpen = false">取消</el-button>
        <el-button type="primary" :loading="sending" :disabled="!command.reason.trim()" @click="send">发送模拟指令</el-button>
      </template>
    </Dialog>
  </section>
</template>

<script setup lang="ts">
import PlateInput from '@/components/PlateInput/index.vue'
import { catalogDetail, catalogPage, projectOptions } from '@/api/parking/catalog'
import type { CatalogItem } from '@/api/parking/catalog'
import { deviceCommands, deviceMessages, devicePresence, eventTime, sendDeviceCommand } from '@/api/parking/devices'
import type { DeviceCommand, DeviceMessage, DevicePresence } from '@/api/parking/devices'
import { checkPermi } from '@/utils/permission'
import ProjectSelect from '../components/ProjectSelect.vue'
import { useParkingRealtime } from '../components/useParkingRealtime'

defineOptions({ name: 'ParkingMqtt' })
interface TreeRow { key: string; label: string; device?: CatalogItem; children?: TreeRow[] }
const message = useMessage()
const projects = ref<CatalogItem[]>([])
const projectId = ref<number>()
const tree = ref<TreeRow[]>([])
const selected = ref<CatalogItem>()
const paused = ref(false)
const filters = reactive({ pageNo: 1, pageSize: 15, type: undefined as string | undefined, plate: '' })
const types = ['HEARTBEAT', 'PLATE_RECOGNITION', 'PASSAGE_CONFIRMED', 'DEVICE_ONLINE', 'DEVICE_OFFLINE', 'COMMAND_REPLY', 'DEVICE_ALARM', 'INVALID']
const messages = ref<DeviceMessage[]>([])
const commands = ref<DeviceCommand[]>([])
const presence = ref<DevicePresence[]>([])
const total = ref(0)
const detail = ref<DeviceMessage>()
const commandOpen = ref(false)
const command = reactive({ type: '', reason: '', text: '' })
const sending = ref(false)
const canOpen = computed(() => checkPermi(['parking:gate:open']))
const canDebug = computed(() => checkPermi(['parking:device:debug-send']))
let currentRequest = 0
const realtimeProject = computed(() => selected.value?.projectId)
const realtimeLane = computed(() => selected.value?.laneId)
useParkingRealtime(realtimeProject, () => paused.value ? undefined : refresh(), realtimeLane, true)

async function loadTree() {
  selected.value = undefined
  tree.value = []
  const project = projectId.value
  if (!project) return
  const params = { projectId: project, pageNo: 1, pageSize: 100 }
  const [{ list: lanes }, { list: devices }] = await Promise.all([catalogPage('lane', params), catalogPage('device', params)])
  if (project !== projectId.value) return
  tree.value = lanes.map((lane) => ({
    key: 'lane-' + lane.id, label: lane.name,
    children: devices.filter((device) => device.laneId === lane.id).map((device) => ({
      key: 'device-' + device.id, label: device.name, device
    }))
  }))
}

function selectDevice(row: TreeRow) {
  if (!row.device) return
  selected.value = row.device
  messages.value = []
  commands.value = []
  presence.value = []
  return search()
}

async function refresh() {
  const id = selected.value?.id
  if (!id) return
  const idOfRequest = ++currentRequest
  try {
    const [device, page, history, states] = await Promise.all([
      catalogDetail('device', id), deviceMessages({ deviceId: id, ...filters, plate: filters.plate || undefined }),
      deviceCommands(id), devicePresence(id)
    ])
    if (id !== selected.value?.id || currentRequest !== idOfRequest) return
    selected.value = device
    messages.value = page.list
    total.value = page.total
    commands.value = history
    presence.value = states.list
  } catch {
    paused.value = true
  }
}

function search() {
  filters.pageNo = 1
  return refresh()
}

function toggle() {
  paused.value = !paused.value
  if (!paused.value) void refresh()
}

function prepare(type: string) {
  Object.assign(command, { type, reason: '', text: '' })
  commandOpen.value = true
}

async function send() {
  if (!selected.value || !command.reason.trim()) return
  sending.value = true
  try {
    await sendDeviceCommand({ deviceId: selected.value.id, ...command })
    commandOpen.value = false
    message.success('模拟指令已登记，请查看执行回执')
    await refresh()
  } finally {
    sending.value = false
  }
}

function format(value?: string) {
  if (!value) return '暂无报文'
  try { return JSON.stringify(JSON.parse(value), null, 2) } catch { return value }
}

onMounted(async () => {
  projects.value = await projectOptions()
  projectId.value = projects.value[0]?.id
  await loadTree()
})
</script>

<style scoped>
header, .device-summary { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
header { margin: 6px 0 18px; }
h1 { font-size: 25px; margin: 0; }
h2 { font-size: 17px; margin: 0 0 10px; }
p { color: var(--el-text-color-secondary); margin: 0; }
.mqtt-columns { display: grid; grid-template-columns: minmax(195px, 240px) minmax(0, 1fr); gap: 16px; align-items: start; }
.device-picker :deep(.el-tree) { margin-top: 12px; }
.mqtt-content { min-width: 0; }
.command-actions { margin: 18px 0 10px; }
pre { min-height: 150px; max-height: 52vh; overflow: auto; padding: 14px; background: var(--el-fill-color-light); border-radius: 5px; }
.mqtt-content :deep(.cell) { padding-inline: 6px; }
@media (max-width: 1300px) { .mqtt-columns { grid-template-columns: 1fr; } }
</style>

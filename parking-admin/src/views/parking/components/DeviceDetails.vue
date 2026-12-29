<template>
  <Dialog :model-value="open" :title="device?.name || '设备详情'" width="860px" @update:model-value="emit('update:open', $event)">
    <el-tabs v-if="device">
      <el-tab-pane label="基本信息">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="项目">{{ project?.name }}</el-descriptions-item>
          <el-descriptions-item label="区域">{{ area?.name || '—' }}</el-descriptions-item>
          <el-descriptions-item label="通道">{{ lane?.name || '—' }}</el-descriptions-item>
          <el-descriptions-item label="方向">{{ lane?.direction === 'ENTRY' ? '入口' : lane ? '出口' : '—' }}</el-descriptions-item>
          <el-descriptions-item label="品牌与型号">{{ device.brand }} {{ device.model }}</el-descriptions-item>
          <el-descriptions-item label="设备编号">{{ device.code }}</el-descriptions-item>
          <el-descriptions-item label="协议">{{ device.protocolVersion }}</el-descriptions-item>
          <el-descriptions-item label="固件">{{ device.firmwareVersion || '—' }}</el-descriptions-item>
          <el-descriptions-item label="最后心跳">{{ eventTime(device.lastHeartbeat) }}</el-descriptions-item>
          <el-descriptions-item label="最后识别">{{ eventTime(device.lastRecognition) }}</el-descriptions-item>
        </el-descriptions>
      </el-tab-pane>
      <el-tab-pane label="MQTT 连接">
        <el-descriptions :column="1" border>
          <el-descriptions-item label="连接身份">{{ device.code }}</el-descriptions-item>
          <el-descriptions-item label="登记 ClientID">{{ device.clientId }}</el-descriptions-item>
          <el-descriptions-item label="凭据">由 Broker 为设备单独配置</el-descriptions-item>
        </el-descriptions>
      </el-tab-pane>
      <el-tab-pane label="设备能力">
        <el-space v-if="capabilities.length" wrap>
          <el-tag v-for="capability in capabilities" :key="capability">{{ capability }}</el-tag>
        </el-space>
        <el-empty v-else description="当前协议版本无可用能力，或设备未启用" :image-size="64" />
      </el-tab-pane>
      <template v-if="canDebug">
        <el-tab-pane label="通信日志" lazy>
          <el-table :data="messages" empty-text="暂无报文">
            <el-table-column prop="eventType" label="类型" width="160" />
            <el-table-column prop="topic" label="Topic" min-width="210" />
            <el-table-column prop="result" label="结果" width="125" />
            <el-table-column label="时间" width="170"><template #default="{ row }">{{ eventTime(row.recordedAt) }}</template></el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="控制指令" lazy>
          <el-table :data="commands" empty-text="暂无指令">
            <el-table-column prop="commandType" label="指令" width="135" />
            <el-table-column prop="status" label="结果" width="135" />
            <el-table-column prop="reason" label="原因" min-width="170" />
            <el-table-column label="时间" width="170"><template #default="{ row }">{{ eventTime(row.createdAt) }}</template></el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="上下线" lazy>
          <el-table :data="presence" empty-text="暂无上下线记录">
            <el-table-column label="状态" width="100"><template #default="{ row }">{{ row.online ? '在线' : '离线' }}</template></el-table-column>
            <el-table-column prop="reason" label="原因" min-width="170" />
            <el-table-column label="时间" width="180"><template #default="{ row }">{{ eventTime(row.occurredAt) }}</template></el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="设备告警" lazy>
          <el-table :data="alarms" empty-text="暂无设备告警">
            <el-table-column prop="detail" label="告警内容" min-width="180" />
            <el-table-column label="时间" width="180"><template #default="{ row }">{{ eventTime(row.occurredAt) }}</template></el-table-column>
          </el-table>
        </el-tab-pane>
      </template>
      <el-tab-pane label="参数配置">
        <el-empty description="远程参数配置等待适配及设备联调" :image-size="64" />
      </el-tab-pane>
    </el-tabs>
  </Dialog>
</template>
<script setup lang="ts">
import { catalogDetail } from '@/api/parking/catalog'
import type { CatalogItem } from '@/api/parking/catalog'
import { deviceAlarms, deviceCapabilities, deviceCommands, deviceMessages, devicePresence, eventTime } from '@/api/parking/devices'
import type { DeviceCommand, DeviceMessage, DevicePresence } from '@/api/parking/devices'
import { checkPermi } from '@/utils/permission'

const props = defineProps<{ open: boolean; deviceId?: number }>()
const emit = defineEmits<{ 'update:open': [value: boolean] }>()
const device = ref<CatalogItem>()
const project = ref<CatalogItem>()
const area = ref<CatalogItem>()
const lane = ref<CatalogItem>()
const capabilities = ref<string[]>([])
const messages = ref<DeviceMessage[]>([])
const commands = ref<DeviceCommand[]>([])
const presence = ref<DevicePresence[]>([])
const alarms = ref<Array<{ id: number; detail: string; occurredAt: string | number }>>([])
const canDebug = computed(() => checkPermi(['parking:device:debug']))
let request = 0

watch(() => [props.open, props.deviceId] as const, async ([open, id]) => {
  const current = ++request
  if (!open || !id) return
  device.value = project.value = area.value = lane.value = undefined
  capabilities.value = []
  messages.value = commands.value = presence.value = alarms.value = []
  const [item, caps] = await Promise.all([catalogDetail('device', id), deviceCapabilities(id)])
  if (current !== request) return
  device.value = item
  capabilities.value = caps
  const [parent, channel] = await Promise.all([
    item.projectId ? catalogDetail('project', item.projectId) : Promise.resolve(undefined),
    item.laneId ? catalogDetail('lane', item.laneId) : Promise.resolve(undefined)
  ])
  if (current !== request) return
  project.value = parent
  lane.value = channel
  if (channel?.areaId) {
    const region = await catalogDetail('area', channel.areaId)
    if (current === request) area.value = region
  }
  if (canDebug.value) {
    const [recent, history, states, alerts] = await Promise.all([
      deviceMessages({ deviceId: id, pageNo: 1, pageSize: 12 }), deviceCommands(id), devicePresence(id), deviceAlarms(id)
    ])
    if (current !== request) return
    messages.value = recent.list
    commands.value = history
    presence.value = states.list
    alarms.value = alerts
  }
})
</script>

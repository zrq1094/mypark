<template>
  <el-button type="primary" plain :disabled="!projectId" @click="open('LIST_ADD')">白名单下载</el-button>
  <el-button type="danger" plain :disabled="!projectId" @click="open('LIST_CLEAR')">白名单清空</el-button>
  <el-button type="danger" plain :disabled="!projectId" @click="open('LIST_DELETE')">白名单删除</el-button>
  <Dialog v-model="visible" :title="titles[action]" width="min(540px, 95vw)" :fullscreen="false"
    :show-close="!busy" :close-on-press-escape="!busy" :close-on-click-modal="false">
    <el-form label-position="top">
      <el-form-item label="目标相机">
        <el-select v-model="cameraId" filterable placeholder="请选择华夏、臻识或芊熠相机" :loading="loading"
          no-data-text="当前项目没有可用的华夏、臻识或芊熠相机" :disabled="busy || sent">
          <el-option v-for="c in cameras" :key="c.id" :value="c.id" :disabled="!c.online"
            :label="c.name + '（' + c.code + '）' + (c.online ? '' : ' 离线')" />
        </el-select>
      </el-form-item>
      <template v-if="action !== 'LIST_CLEAR'">
        <p v-if="camera?.brand === 'QY'">芊熠每批最多 10 个车牌，按设备回执自动分批。删除仅针对白名单。</p>
        <strong>已选 {{ cards.length }} 条月租，共 {{ plates.length }} 个车牌</strong>
        <p style="max-height: 120px; overflow: auto; overflow-wrap: anywhere">{{ plates.join('、') }}</p>
      </template>
      <el-alert :closable="false" :type="action === 'LIST_ADD' ? 'info' : 'warning'" :title="camera?.brand === 'QY' && action === 'LIST_DELETE' ? '按车牌删除相机白名单，平台月租记录保留。' : tips[action]" />
      <el-checkbox v-if="action === 'LIST_CLEAR'" v-model="confirmed" :disabled="busy || sent">
        我确认清空这台相机的全部名单（可能包含黑名单）
      </el-checkbox>
      <p v-if="result" role="status">{{ result }}</p>
    </el-form>
    <template #footer>
      <el-button :disabled="busy" @click="visible = false">{{ sent ? '关闭' : '取消' }}</el-button>
      <el-button v-if="!sent" :type="action === 'LIST_ADD' ? 'primary' : 'danger'" :loading="busy"
        :disabled="!camera || (action === 'LIST_CLEAR' && !confirmed)" @click="submit">
        {{ action === 'LIST_CLEAR' ? '确认清空全部名单' : action === 'LIST_ADD' ? '确认下载' : '确认删除' }}
      </el-button>
    </template>
  </Dialog>
</template>

<script setup lang="ts">
import request from '@/config/axios'
import { catalogPage, type CatalogItem } from '@/api/parking/catalog'
import type { LedgerRow } from '@/api/parking/ledger'

const props = defineProps<{ projectId?: number; rows: LedgerRow[] }>()
const titles = { LIST_ADD: '白名单下载', LIST_CLEAR: '白名单清空', LIST_DELETE: '白名单删除' }
const tips = {
  LIST_ADD: '按月租有效期将车牌添加到相机白名单。相机按车牌管理，无法限制多车共享车位数量。',
  LIST_CLEAR: '此操作不可撤销，将清空相机内所有来源的白名单，也可能影响黑名单，与勾选范围无关。平台月租记录保留。',
  LIST_DELETE: '相机按车牌删除，无法区分黑白名单或有效期。平台月租记录保留。'
}
const message = useMessage()
const action = ref<keyof typeof titles>('LIST_ADD')
const visible = ref(false)
const confirmed = ref(false)
const busy = ref(false)
const sent = ref(false)
const result = ref('')
const loading = ref(false)
const cameras = ref<CatalogItem[]>([])
const cameraId = ref<number>()
const camera = computed(() => cameras.value.find(c => c.id === cameraId.value))
const plates = ref<string[]>([])
const cards = ref<{ id: number; revision: number }[]>([])
let generation = 0
async function open(kind: keyof typeof titles) {
  const projectId = props.projectId
  if (!projectId || busy.value) return
  const rows = kind === 'LIST_CLEAR' ? [] : props.rows
  if (kind !== 'LIST_CLEAR' && !rows.length) return message.warning('请先勾选月租车辆')
  plates.value = rows.flatMap(r => String(r.plateNo).split(','))
  if (plates.value.length > 100) return message.warning('每次最多 100 个车牌，请分批勾选')
  cards.value = rows.map(r => ({ id: r.id, revision: Number(r.revision) }))
  action.value = kind
  cameraId.value = undefined
  cameras.value = []
  confirmed.value = sent.value = false
  result.value = ''
  visible.value = loading.value = true
  const current = ++generation
  try {
    let count = 0
    for (let pageNo = 1; ; pageNo++) {
      const page = await catalogPage('device', { projectId, enabled: true, pageNo, pageSize: 100 })
      if (current !== generation || !visible.value) return
      cameras.value.push(...page.list.filter(c => (c.brand === 'HX' && c.protocolVersion === '1.21') || (c.brand === 'VZ' && c.protocolVersion === '1.0') || (c.brand === 'QY' && c.protocolVersion === '4.23')))
      count += page.list.length
      if (!page.list.length || count >= page.total) break
    }
  } finally {
    if (current === generation) loading.value = false
  }
}
type Receipt = { commandId: string; status: string; result?: string }
async function submit() {
  const target = camera.value
  if (!target || busy.value || sent.value) return
  const projectId = props.projectId
  const total = plates.value.length
  const batches = target.brand === 'QY' ? Math.max(1, Math.ceil(total / 10)) : 1
  let completed = 0
  busy.value = true
  try {
    for (let batch = 0; batch < batches; batch++) {
      if (batch > 0) await new Promise(resolve => setTimeout(resolve, 1100))
      if (!visible.value || props.projectId !== projectId || target.id !== cameraId.value) {
        result.value = '项目或相机已变化，已停止后续批次'
        return
      }
      result.value = `第 ${batch + 1}/${batches} 批，等待相机回执…`
      const commandId = await request.post<string>({ url: '/parking/device/hx/monthly-list', data: {
        projectId, deviceId: target.id, serial: target.code, batch, total,
        action: action.value, cards: cards.value, confirmAll: confirmed.value
      } })
      sent.value = true
      for (let i = 0; i < 8; i++) {
        await new Promise(resolve => setTimeout(resolve, 750))
        const state = await request.get<{ records: Receipt[] }>({
          url: '/parking/device/hx/state', params: { deviceId: target.id }
        })
        const row = state.records.find(r => r.commandId === commandId)
        if (!row || ['CREATED', 'PUBLISHED'].includes(row.status)) continue
        if (row.status !== 'EXECUTED') {
          result.value = `已成功 ${completed}/${batches} 批，第 ${batch + 1} 批未确认成功，${row.result || row.status}`
          return
        }
        completed++
        break
      }
      if (completed !== batch + 1) {
        result.value = `已成功 ${completed}/${batches} 批，第 ${batch + 1} 批未收到回执，请核对指令记录。`
        return
      }
    }
    result.value = `相机已应答成功，共 ${completed} 批`
  } catch {
    result.value = `已成功 ${completed}/${batches} 批，其余结果请在设备管理中核对。`
  } finally {
    busy.value = false
  }
}
</script>

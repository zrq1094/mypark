<template>
  <Dialog v-model="visible" :title="draft.id ? '编辑月租' : '新增月租'" width="min(860px, 96vw)"
    :close-on-press-escape="!saving" :show-close="!saving" scroll max-height="72vh">
    <el-form class="monthly-form" label-width="108px" :disabled="saving" @submit.prevent="save">
      <h3 class="wide">车主信息</h3>
      <el-form-item label="车主编号"><el-input :model-value="draft.ownerNo" readonly placeholder="保存后自动生成 8 位数字" /></el-form-item>
      <el-form-item label="车主姓名"><el-input v-model.trim="draft.ownerName" maxlength="64" /></el-form-item>
      <el-form-item label="手机号码"><el-input v-model.trim="draft.mobile" type="tel" maxlength="24" /></el-form-item>
      <el-form-item label="车主住址"><el-input v-model.trim="draft.address" maxlength="255" /></el-form-item>
      <div class="wide toolbar">
        <h3>绑定车辆</h3>
        <el-button type="primary" :disabled="vehicles.length >= 20" @click="addVehicle">＋ 新增车辆</el-button>
        <small>车辆数 {{ vehicles.length }} / 20</small>
      </div>
      <div class="wide fleet">
        <el-table :data="vehicles" border max-height="280" row-key="key">
          <el-table-column label="车牌号" width="195">
            <template #default="{ row }"><PlateInput v-model.trim="row.plate" placeholder="请输入车牌号" maxlength="24" /></template>
          </el-table-column>
          <el-table-column label="车辆备注" min-width="160">
            <template #default="{ row }"><el-input v-model.trim="row.note" maxlength="100" placeholder="选填" /></template>
          </el-table-column>
          <el-table-column label="操作" width="80" align="center">
            <template #default="{ $index }"><el-button link type="danger" :disabled="vehicles.length === 1" @click="vehicles.splice($index, 1)">删除</el-button></template>
          </el-table-column>
        </el-table>
      </div>
      <h3 class="wide">停车权限</h3>
      <el-form-item class="wide" label="可停区域" required>
        <el-radio-group v-model="limited">
          <el-radio :value="false">全部停车区域</el-radio>
          <el-radio :value="true">指定停车区域</el-radio>
        </el-radio-group>
        <el-select v-if="limited" v-model="selected" multiple filterable placeholder="请选择一个或多个停车区域">
          <el-option v-for="a in areas" :key="a.id" :label="a.name" :value="a.id" :disabled="!a.enabled" />
        </el-select>
      </el-form-item>
      <el-form-item label="车辆类型" required>
        <el-select v-model="draft.vehicleTypeId" @change="changeType" filterable placeholder="请选择车辆类型" no-data-text="请先新增车辆类型">
          <el-option v-for="item in types" :key="item.id" :value="item.id!" :label="item.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="车位数" required>
        <el-input-number v-model="draft.spaceCount" :disabled="binding" @change="reprice" :min="1" :max="99999" :precision="0" controls-position="right" />
      </el-form-item>
      <el-form-item label="车位号"><el-input v-model.trim="draft.spaceNo" maxlength="64" /></el-form-item>
      <el-form-item label="车位名称"><el-input v-model.trim="draft.spaceName" maxlength="100" /></el-form-item>
      <small class="wide">所有车辆共用车辆类型和车位数。超额车辆按本项目「车场设置 → 收费设置」中的一位多车策略处理。</small>
      <h3 class="wide">收费与有效期</h3>
      <el-form-item class="wide" label="收费套餐" required>
        <el-select v-model="period" placeholder="请选择收费套餐" no-data-text="请先设置月租车收费规则" @change="reprice">
          <el-option v-for="term in options" :key="term.months" :value="term.months"
            :label="term.label + '（' + term.months + '个月） · ' + yuan(rate?.[term.key]) + ' / 车位'" />
          <el-option :value="0" label="自定义" />
          <el-option v-if="period && !options.some(t => t.months === period)" :value="period"
            :label="period + '个月（原套餐已停用）'" disabled />
        </el-select>
        <small v-if="quoting">正在计算应付金额及结束时间…</small>
        <small v-else-if="period === 0">手动填写开始时间、到期时间和整笔应付金额，车位数不影响金额。</small>
        <small v-else-if="binding">首次绑定套餐保留原金额和有效期，延长有效期请用列表中的续费。</small>
        <small v-else-if="period">{{ quoteOk ? '本次单价 ' + yuan(unit) + ' × ' + draft.spaceCount + ' 个车位' : '请选择可用套餐' }}</small>
        <small v-else-if="!options.length">可选自定义，或先设置固定套餐价格。</small>
      </el-form-item>
      <el-form-item label="开始时间" required><el-date-picker v-model="draft.startsAt" :disabled="period !== 0 && (binding || !!renewalStart)" @change="reprice" type="datetime" /></el-form-item>
      <el-form-item label="到期时间" required><el-date-picker v-model="draft.endsAt" :disabled="period !== 0" type="datetime" /></el-form-item>
      <el-form-item label="应付金额（元）" required>
        <el-input-number :key="period === 0 ? 'custom' : 'fixed'" v-model="draft.due" :disabled="period !== 0" :min="0" :max="999999999.99" :precision="2" :step="0.01" :controls="false" />
      </el-form-item>
      <el-form-item label="支付金额（元）">
        <el-input-number v-model="draft.paid" :min="0" :max="999999999.99" :precision="2" :step="0.01" :controls="false" />
      </el-form-item>
      <el-form-item class="wide" label="备注">
        <el-input v-model="draft.remark" type="textarea" maxlength="240" show-word-limit />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="quoting || !quoteOk" @click="save">保存</el-button>
    </template>
  </Dialog>
</template>

<script setup lang="ts">
import { warnDebt } from '@/api/parking/settings'
import PlateInput from '@/components/PlateInput/index.vue'
import { listMonthlyRates, quoteMonthly, terms, type MonthlyRate } from '@/api/parking/monthlyRate'
import { yuan } from '@/api/parking/ledger'
import { getVehicleTypes, type VehicleType } from '@/api/parking/vehicleType'
import { saveParkingData, type LedgerRow } from '@/api/parking/ledger'

import request from '@/config/axios'

type Area = { id: number; name: string; enabled: boolean }
const areas = ref<Area[]>([])
const selected = ref<number[]>([])
const limited = ref(false)
let sequence = 0
const vehicles = ref<{ key: number; plate: string; note: string }[]>([])
function addVehicle() {
  vehicles.value.push({ key: ++sequence, plate: '', note: '' })
}
const listAreas = (projectId: number) =>
  request.get<Area[]>({ url: '/parking/vehicle/monthly/areas', params: { projectId } })

const props = defineProps<{ projectId: number }>()
const emit = defineEmits(['saved'])
const message = useMessage()
const visible = ref(false)
const saving = ref(false)
const types = ref<VehicleType[]>([])

function asDate(value: LedgerRow[string], fallback: number) {
  if (typeof value === 'number') return new Date(value)
  if (!value) return new Date(fallback)
  const text = String(value).replace(' ', 'T')
  return new Date(/(?:Z|[+-]\d\d:\d\d)$/.test(text) ? text : text + 'Z')
}

function initial(row?: LedgerRow) {
  const now = Date.now()
  return {
    id: row?.id, ownerNo: String(row?.ownerNo ?? ''),
    vehicleTypeId: row?.vehicleTypeId ? Number(row.vehicleTypeId) : types.value.find(t => t.category === 'MONTHLY')?.id,
    spaceNo: String(row?.spaceNo ?? ''), spaceName: String(row?.spaceName ?? ''), spaceCount: Number(row?.spaceCount ?? 1),
    startsAt: asDate(row?.startsAt, now), endsAt: row ? asDate(row.endsAt, now) : undefined,
    ownerName: String(row?.ownerName ?? ''), mobile: String(row?.mobile ?? ''), address: String(row?.address ?? ''),
    due: row ? Number(row.dueCents ?? 0) / 100 : undefined, paid: Number(row?.paidCents ?? 0) / 100, remark: String(row?.remark ?? '')
  }
}
const draft = ref(initial())
const rates = ref<MonthlyRate[]>([])
const period = ref<number>()
const binding = ref(false)
let original = initial()
const renewalStart = ref<Date>()
const version = ref(0)
const rate = computed(() => rates.value.find(r => r.vehicleTypeId === draft.value.vehicleTypeId))
const options = computed(() => terms.filter(t => rate.value?.[t.key] != null))
const quoting = ref(false)
const quoteOk = ref(true)
const unit = ref(0)
let quoteId = 0
function changeType() {
  period.value = undefined
  reprice()
}
async function reprice() {
  const key = ++quoteId
  const { vehicleTypeId, spaceCount, startsAt } = draft.value
  quoteOk.value = false
  quoting.value = false
  if (period.value === 0) {
    quoteOk.value = true
    return
  }
  if (binding.value || renewalStart.value) draft.value.startsAt = original.startsAt
  if (binding.value) {
    draft.value.endsAt = original.endsAt
    draft.value.due = original.due
  }
  if (!period.value || !vehicleTypeId || !spaceCount || !startsAt) return
  if (binding.value) {
    quoteOk.value = options.value.some(t => t.months === period.value)
    return
  }
  quoting.value = true
  try {
    const data = await quoteMonthly({ projectId: props.projectId, vehicleTypeId, spaceCount, startsAt: renewalStart.value ?? startsAt, months: period.value })
    if (key !== quoteId) return
    draft.value.due = data.dueCents / 100
    draft.value.endsAt = new Date(data.endsAtMillis)
    unit.value = data.unitCents
    quoteOk.value = true
  } finally {
    if (key === quoteId) quoting.value = false
  }
}
let revision = 0
async function open(row?: LedgerRow) {
  const current = ++revision
  const [data, prices, zones] = await Promise.all([getVehicleTypes(), listMonthlyRates(props.projectId), listAreas(props.projectId)])
  if (current !== revision) return
  types.value = data.items.filter(t => t.category === 'MONTHLY')
  areas.value = zones
  selected.value = String(row?.areaIds ?? '').split(',').filter(Boolean).map(Number)
  limited.value = selected.value.length > 0
  const notes: string[] = JSON.parse(String(row?.plateNotes || '[]'))
  vehicles.value = String(row?.plateNo ?? '').split(',').map((plate, index) => ({
    key: ++sequence, plate, note: notes[index] ?? ''
  }))
  rates.value = prices
  original = initial(row)
  draft.value = { ...original }
  period.value = row?.packageMonths == null ? undefined : Number(row.packageMonths)
  binding.value = !!row && period.value == null
  renewalStart.value = row?.renewalStart ? asDate(row.renewalStart, 0) : undefined
  version.value = Number(row?.revision ?? 0)
  unit.value = Math.round(Number(row?.dueCents ?? 0) / draft.value.spaceCount)
  quoteId++
  quoting.value = false
  quoteOk.value = period.value != null
  visible.value = true
}
defineExpose({ open })

async function save() {
  if (saving.value || quoting.value || !quoteOk.value || period.value == null) return
  const { ownerNo, due, paid, ...fields } = draft.value
  const plates = vehicles.value.map(v => v.plate.trim().toUpperCase())
  const plateNotes = vehicles.value.map(v => v.note)
  const areaIds = limited.value ? selected.value : []
  if (limited.value && (!areaIds.length || areaIds.some(id => !areas.value.some(a => a.enabled && a.id === id)))) {
    return message.warning('请选择当前车场已启用的停车区域')
  }
  if (!plates.length || plates.length > 20 || plates.some(p => !/^[\p{L}\p{N}-]{2,24}$/u.test(p))) {
    return message.warning('请输入 1 至 20 个有效车牌，每个车牌 2 至 24 个字符')
  }
  if (new Set(plates).size !== plates.length) return message.warning('车牌号重复，请检查')
  if (!fields.vehicleTypeId || !fields.spaceCount) return message.warning('请选择车辆类型并填写车位数')
  const base = period.value === 0 ? fields.startsAt : renewalStart.value ?? fields.startsAt
  if (!fields.startsAt || !fields.endsAt || !base || base >= fields.endsAt) {
    return message.warning('到期时间应晚于本期起算时间')
  }
  if (fields.mobile && !/^[+0-9 ()-]{5,24}$/.test(fields.mobile)) return message.warning('请检查手机号码')
  if (due == null || paid == null) return message.warning('请填写应付金额和支付金额')
  saving.value = true
  try {
    await warnDebt(props.projectId, plates)
    await saveParkingData('vehicle/monthly/' + (fields.id ? 'update' : 'create'), {
      ...fields, projectId: props.projectId, packageMonths: period.value, revision: version.value, plates, plateNotes, areaIds, dueCents: Math.round(due * 100), paidCents: Math.round(paid * 100)
    }, Boolean(fields.id))
    visible.value = false
    message.success('月租已保存')
    emit('saved')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.monthly-form { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 14px; padding: 6px 14px 0 0; }
h3 { font-size: 15px; line-height: 20px; margin: 0; border-left: 3px solid var(--el-color-primary); padding-left: 10px; }
h3.wide, .toolbar { margin: 8px 0 16px; }
.toolbar { display: flex; align-items: center; gap: 14px; flex-wrap: wrap; }
.fleet { min-width: 0; margin-bottom: 14px; }
.fleet :deep(th.el-table__cell) { background: var(--el-fill-color-light); }
small.wide { margin: -6px 0 14px 14px; }
.wide { grid-column: 1 / -1; }
small { color: var(--el-text-color-secondary); line-height: 22px; }
.monthly-form :deep(.el-input-number), .monthly-form :deep(.el-date-editor) { width: 100%; }
@media (max-width: 680px) { .monthly-form { grid-template-columns: minmax(0, 1fr); } }
</style>

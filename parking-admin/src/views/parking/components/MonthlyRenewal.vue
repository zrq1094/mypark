<template>
  <Dialog v-model="visible" title="月租续费" width="min(550px, 96vw)" :fullscreen="false"
    :show-close="!saving" :close-on-press-escape="!saving" scroll max-height="70vh">
    <div class="plates">{{ String(row?.plateNo ?? '').split(',').join('、') }}</div>
    <p>{{ row?.typeName || '未设置车辆类型' }} · {{ row?.spaceCount }} 个车位 · 同一条月租下的车牌一起续费</p>
    <el-form label-width="116px" :disabled="saving" @submit.prevent="submit">
      <el-form-item label="原到期时间">{{ eventTime(row?.endsAt as string | number) }}</el-form-item>
      <el-form-item label="收费套餐" required>
        <el-select v-model="months" :loading="loading" placeholder="请选择续费套餐" @change="changeTerm"
          no-data-text="暂无可用套餐">
          <el-option v-for="term in options" :key="term.months" :value="term.months"
            :label="term.label + '（' + term.months + '个月） · ' + yuan(rate?.[term.key]) + ' / 车位'" />
          <el-option :value="0" label="自定义" />
        </el-select>
      </el-form-item>
      <el-alert v-if="!loading && !options.length && months !== 0" type="warning" :closable="false" show-icon
        title="暂无固定套餐，可选自定义或先设置套餐价格。" />
      <template v-if="months === 0">
        <el-form-item label="开始时间">
          <el-date-picker v-model="customStart" type="datetime" placeholder="留空自动起算" @change="preview" />
          <small v-if="!customStart">留空时，未到期从原到期时间接续，已过期从确认时起算。</small>
          <el-alert v-else type="warning" :closable="false" title="手选起止时间将覆盖当前有效期，原期限保留在续费记录中。" />
        </el-form-item>
        <el-form-item label="到期时间" required>
          <el-date-picker v-model="customEnd" type="datetime" placeholder="选择续费后到期时间" @change="preview" />
        </el-form-item>
        <el-form-item label="应付金额（元）" required>
          <el-input-number v-model="customDue" :min="0" :max="999999999.99" :precision="2" :step="0.01" :controls="false"
            placeholder="整笔应付金额" @change="preview" />
          <small>按整笔金额收费，不再乘以车位数。</small>
        </el-form-item>
      </template>
      <div v-if="quote" class="summary">
        <div>续费起算时间 <span>{{ eventTime(quote.startsAtMillis) }}</span></div>
        <div>续费后到期时间 <strong>{{ eventTime(quote.endsAtMillis) }}</strong></div>
        <div>应付金额 <span><template v-if="months !== 0">{{ yuan(quote.unitCents) }} × {{ row?.spaceCount }} = </template><strong>{{ yuan(quote.dueCents) }}</strong></span></div>
        <small v-if="!customStart">{{ quote.expired ? '已过期，实际从确认续费时开始计算。' : '未到期，从原到期时间接续，保留剩余有效期。' }}</small>
      </div>
      <p v-if="quoting">正在计算续费金额及到期时间…</p>
      <el-form-item v-if="quote" label="支付金额（元）" required>
        <el-input-number v-model="paid" :precision="2" :step="0.01" :min="0" :max="999999999.99" :controls="false"
          placeholder="填写本次实收金额" />
        <small>仅登记实收金额，确认后更新有效期，不发起扣款。</small>
      </el-form-item>
      <el-form-item v-if="quote && paid != null && paid > 0" label="收款方式" required>
        <el-select v-model="paymentMethod" placeholder="请选择实际收款方式">
          <el-option v-for="(label, code) in paymentMethods" :key="code" :value="code" :label="label" />
        </el-select>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :disabled="!quote || paid == null || (paid > 0 && !paymentMethod) || quoting" :loading="saving" @click="submit">确认续费</el-button>
    </template>
  </Dialog>
</template>

<script setup lang="ts">
import { warnDebt } from '@/api/parking/settings'
import request from '@/config/axios'
import { eventTime } from '@/api/parking/devices'
import { paymentMethods, type LedgerRow, yuan } from '@/api/parking/ledger'
import { listMonthlyRates, terms, type MonthlyRate } from '@/api/parking/monthlyRate'

interface Quote {
  originalEndMillis: number
  startsAtMillis: number
  endsAtMillis: number
  unitCents: number | null
  dueCents: number
  expired: boolean
}
const props = defineProps<{ projectId: number }>()
const emit = defineEmits(['saved'])
const message = useMessage()
const row = ref<LedgerRow>()
const visible = ref(false)
const saving = ref(false)
const loading = ref(false)
const quoting = ref(false)
const rate = ref<MonthlyRate>()
const options = computed(() => terms.filter(t => rate.value?.[t.key] != null))
const months = ref<number>()
const customStart = ref<Date>()
const customEnd = ref<Date>()
const customDue = ref<number>()
const paymentMethod = ref<string>()
const paid = ref<number>()
const quote = ref<Quote>()
const base = '/parking/vehicle/monthly/renew'
const payload = () => ({ projectId: props.projectId, id: row.value?.id, revision: row.value?.revision, months: months.value,
  ...(months.value === 0 ? { customStart: customStart.value, customEnd: customEnd.value, dueCents: customDue.value == null ? undefined : Math.round(customDue.value * 100) } : {})
})
let version = 0
async function open(item: LedgerRow) {
  if (saving.value) return
  const current = ++version
  row.value = item
  rate.value = undefined
  months.value = undefined
  paymentMethod.value = undefined
  paid.value = undefined
  quote.value = undefined
  quoting.value = false
  visible.value = true
  loading.value = true
  try {
    const data = await listMonthlyRates(props.projectId)
    if (current !== version) return
    rate.value = data.find(r => r.vehicleTypeId === item.vehicleTypeId)
    months.value = item.packageMonths != null && Number(item.packageMonths) === 0 ? 0 : options.value.find(t => t.months === Number(item.packageMonths))?.months
  } finally {
    if (current === version) loading.value = false
  }
  await changeTerm()
}
defineExpose({ open })
async function changeTerm() {
  customStart.value = undefined
  customEnd.value = undefined
  customDue.value = undefined
  await preview()
}
async function preview() {
  const current = ++version
  quoting.value = false
  quote.value = undefined
  paid.value = undefined
  if (months.value == null || (months.value === 0 && (!customEnd.value || customDue.value == null))) return
  if (months.value === 0 && customStart.value && customEnd.value && customStart.value >= customEnd.value) {
    return message.warning('到期时间应晚于开始时间')
  }
  quoting.value = true
  try {
    const data = await request.post<Quote>({ url: base + '-preview', data: payload() })
    if (current !== version) return
    quote.value = data
    if (data.dueCents === 0) paid.value = 0
  } finally {
    if (current === version) quoting.value = false
  }
}
async function submit() {
  if (!quote.value || saving.value || quoting.value || paid.value == null || (paid.value > 0 && !paymentMethod.value)) return
  if (months.value === 0 && ((customStart.value && customStart.value.getTime() !== quote.value.startsAtMillis) ||
    customEnd.value?.getTime() !== quote.value.endsAtMillis ||
    customDue.value == null || Math.round(customDue.value * 100) !== quote.value.dueCents)) return preview()
  saving.value = true
  try {
    await warnDebt(props.projectId, String(row.value?.plateNo || '').split(','))
    const result = await request.post<Quote>({ url: base, data: {
      ...payload(), paymentMethod: paid.value > 0 ? paymentMethod.value : undefined,
      dueCents: quote.value.dueCents, paidCents: Math.round(paid.value * 100)
    } })
    visible.value = false
    message.success('续费成功，到期时间为 ' + eventTime(result.endsAtMillis))
    emit('saved')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.plates { font-weight: 600; font-size: 17px; overflow-wrap: anywhere; }
p, small { color: var(--el-text-color-secondary); line-height: 1.6; }
small { display: block; width: 100%; margin-top: 6px; }
.summary { background: var(--el-fill-color-light); padding: 12px 16px; border-radius: 6px; margin-bottom: 16px; }
.summary div { display: flex; justify-content: space-between; gap: 10px; line-height: 2; flex-wrap: wrap; }
.summary strong { color: var(--el-color-primary); }
</style>

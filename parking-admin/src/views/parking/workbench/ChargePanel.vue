<template>
  <div class="charge">
    <div class="columns">
      <div class="fields">
        <div class="field">
          <label for="charge-plate">车牌号码：</label>
          <div class="lookup">
            <input id="charge-plate" v-model="plate" maxlength="24" placeholder="等待识别"
              :readonly="!canView" @input="edited" @keydown.enter.prevent="lookup(false)" />
            <PlateKeyboard v-if="canView" v-model="plate" @input="edited" />
            <button type="button" :disabled="!canView || loading" aria-label="查询在场车牌"
              :title="canView ? '查询在场车牌' : '缺少通行记录查询权限'" @click="lookup(false)">
              <Icon icon="ep:search" :size="15" />
            </button>
            <el-popover :visible="showMatches" placement="top-start" :width="300" :show-arrow="false">
              <template #reference>
                <button type="button" :disabled="!canView || loading"
                  :title="canView ? '选择在场车辆核对信息' : '缺少通行记录查询权限'"
                  @click="showMatches ? showMatches = false : lookup(true)">人工匹配</button>
              </template>
              <div class="match-head">在场车辆 · 入场时间<button aria-label="关闭匹配" @click="showMatches = false">×</button></div>
              <div class="matches">
                <button v-for="row in matches" :key="row.id" @click="choose(row)">
                  <b>{{ row.plateNo }}</b><span>{{ time(row.entryAt) }}</span>
                </button>
              </div>
              <div v-if="!matches.length">未找到匹配的在场车辆</div>
            </el-popover>
          </div>
        </div>
        <div class="field"><b>车牌颜色：</b><div class="box" title="按识别到的车牌颜色显示，暂不支持修改">{{ color }}</div></div>
        <div class="field"><b>免费原因：</b><div class="box muted" title="免费放行将登记全额减免">{{ freeReason }}</div></div>
        <div class="field"><b>优惠券：</b>
          <el-button v-if="canUse" size="small" type="primary" plain :disabled="!live || busy || !due || !!lane.discountCents" @click="openCoupon">
            {{ lane.discountCents ? '已抵扣' : '选券 / 输入券码' }}
          </el-button><span v-else>无用券权限</span>
          <el-dialog v-model="couponOpen" append-to-body width="440px" title="停车优惠券" :close-on-click-modal="false" @closed="busy=false">
            <p>{{lane.plateNo}} · 订单 #{{lane.orderId}}</p>
            <el-select v-if="choices.length" :model-value="choices.find(c=>c.code===code)?.code" clearable filterable :disabled="submitting"
              placeholder="选择当前车牌可用券" style="width:100%;margin-bottom:12px" @change="code=$event || ''">
              <el-option v-for="c in choices" :key="c.code" :value="c.code" :label="c.name+' · '+(c.amount==null?'免费':money(c.amount))+' · '+c.code.slice(0,6)"/>
            </el-select>
            <el-input v-model.trim="code" :disabled="submitting" clearable maxlength="40" placeholder="输入或粘贴单次券码" />
            <p v-if="quote">原价 {{money(quote.original)}}　优惠 {{money(quote.discount)}}　实收 {{money(quote.net)}}</p>
            <p v-if="quote?.net===0">抵扣后请核对车辆并点击免费放行。</p>
            <template #footer><el-button @click="couponOpen=false">取消</el-button>
              <el-button type="primary" :disabled="!code" :loading="submitting" @click="applyCoupon">{{ quote?'确认抵扣':'预览金额' }}</el-button>
            </template>
          </el-dialog>
        </div>
        <div class="field"><b>车辆类型：</b><span>{{ vehicle }}</span></div>
        <div class="field"><b>实收金额：</b><div class="box" title="点击人工收费将按此金额登记并开闸">{{ money(due) }}</div></div>
      </div>
      <div class="fields totals">
        <div class="field"><strong v-if="live && !lane.entryAt" class="missing">无入场记录出场</strong></div>
        <div class="field"><b>应收金额：</b>{{ money(total) }}</div>
        <div class="field"><b>优惠金额：</b>{{ money(live ? lane.discountCents : null) }}</div>
        <div class="field"><b>已收金额：</b>{{ money(paid) }}</div>
        <div class="field"><b>收费时长：</b>{{ duration }}</div>
        <div class="field">
          <b>计费详情：</b>
          <el-popover placement="top" :width="290" trigger="click">
            <template #reference>
              <button class="bill" aria-label="查看计费详情">{{ status }} <Icon icon="ep:grid" :size="15" /></button>
            </template>
            <div class="bill-info">
              <strong>{{ lane.name }} · {{ plate || '等待识别' }}</strong>
              <span>入场时间　{{ time(entryAt) }}</span>
              <span>出场时间　{{ time(live ? lane.exitAt : null) }}</span>
              <span>待收金额　{{ money(due) }}</span>
              <span v-if="live">指令状态　{{ command || '—' }}</span>
              <span v-else>在场记录仅供核对，未修改车道订单</span>
              <div v-if="live" class="extra"><slot /></div>
            </div>
          </el-popover>
        </div>
      </div>
    </div>
    <small v-if="!live">仅核对在场记录，返回实时后可操作当前订单。</small>
    <small v-else-if="lane.brand === 'SIMULATOR'">模拟车道仅支持模拟付款。</small>
    <small v-else-if="!lane.online">出口相机离线</small>
    <small v-else-if="!canOperate || !cashAllowed || !waiveAllowed">灰色按钮需要相应的设备、开闸或收费权限。</small>
    <small v-else>收到款项后点击人工收费。人工收费和免费放行都会立即提交开闸指令。</small>
    <div class="controls">
      <button class="cash" :disabled="!ready || !cashAllowed || !due" @click="act('CASH')">人工收费</button>
      <button class="voice" :disabled="!ready || !canOperate" @click="act('REPLAY')">语音播报</button>
      <button class="free" :disabled="!ready || !waiveAllowed" @click="act('WAIVE')">免费放行</button>
      <button v-if="cancelAllowed !== false" class="cancel" :disabled="busy || !live || !(cashAllowed || waiveAllowed)"
        @click="act('CANCEL')">取消收费</button>
      <button v-if="!live" @click="reset">返回实时</button>
      <button v-else-if="lane.brand === 'SIMULATOR' && canPay && lane.orderStatus === 'UNPAID' && lane.orderId && lane.dueCents"
        @click="$emit('pay', lane)">模拟付款</button>
    </div>
  </div>
</template>
<script setup lang="ts">
import PlateKeyboard from '@/components/PlateInput/PlateKeyboard.vue'
import request from '@/config/axios'
import { generateUUID } from '@/utils'
import { checkPermi } from '@/utils/permission'
import { ElMessage } from 'element-plus'
import { ledgerPage, type LedgerRow } from '@/api/parking/ledger'
import { eventTime } from '@/api/parking/devices'
import type { WorkbenchLane } from '@/api/parking/operations'

import { deskMoney } from '@/api/parking/settings'
const props = defineProps<{ digits?: number; cancelAllowed?: boolean; projectId: number; lane: WorkbenchLane; records: LedgerRow[];
  canView: boolean; canPay: boolean; command?: string }>()
const emit = defineEmits<{ pay: [lane: WorkbenchLane]; settled: [id: number]; discount: [] }>()
const busy = ref(false)
defineExpose({ busy })
const canOperate = checkPermi(['parking:gate:open']) && checkPermi(['parking:device:query'])
const cashAllowed = canOperate && checkPermi(['parking:workbench:cash'])
const waiveAllowed = canOperate && checkPermi(['parking:workbench:waive'])
const ready = computed(() => live.value && !busy.value && props.lane.online && props.lane.brand !== 'SIMULATOR')
async function act(action: 'CASH' | 'WAIVE' | 'REPLAY' | 'CANCEL') {
  if (action === 'CANCEL' ? props.cancelAllowed === false || busy.value || !live.value || !(cashAllowed || waiveAllowed) : !ready.value) return
  const { passageId, deviceId, laneId, plateNo, orderId, dueCents } = props.lane
  if (!passageId || dueCents == null || !orderId) return
  busy.value = true
  try {
    const result = await request.post<string>({ url:'/parking/workbench/charge', data:{
      projectId: props.projectId, laneId, deviceId, plateNo, orderId, passageId, dueCents, action
    } })
    if (action === 'CANCEL') {
      ElMessage.success(plateNo + (result === 'IN_PARK' ? ' 已取消收费，恢复在场' : ' 已取消本次收费'))
      emit('settled', passageId)
      return
    }
    if (action === 'REPLAY') return ElMessage.success('已向控制卡发送播报指令')
    ElMessage.success(plateNo + (action === 'CASH' ? ' 已登记人工收费' : ' 已登记免费放行') + '，开闸指令已提交')
    emit('settled', passageId)
  } finally {
    busy.value = false
  }
}
const plate = ref('')
const matched = ref<LedgerRow>()
const matches = ref<LedgerRow[]>([])
const showMatches = ref(false)
const loading = ref(false)
let serial = 0
function edited() {
  serial++
  loading.value = false
  showMatches.value = false
  matched.value = undefined
}
function reset() {
  edited()
  plate.value = props.lane.plateNo || ''
}
watch(() => [props.lane.plateNo, props.lane.recognizedAt] as const, (now, old) => {
  if (!old || now[0] !== old[0] || now[1] !== old[1]) reset()
}, { immediate: true })
onDeactivated(reset)
onBeforeUnmount(edited)
function choose(row: LedgerRow) {
  edited()
  plate.value = String(row.plateNo)
  matched.value = row
}
async function lookup(manual: boolean) {
  if (!props.canView || loading.value) return
  const keyword = plate.value.trim().toUpperCase()
  if (!manual && keyword.length < 2) return ElMessage.info('请输入至少两位车牌')
  const seq = ++serial
  loading.value = true
  try {
    const page = await ledgerPage('passage/visits', { projectId: props.projectId, pageNo: 1, pageSize: 20,
      plate: keyword || undefined, orderStatus: 'IN_PARK' })
    if (seq !== serial) return
    matches.value = page.list
    const exact = page.list.find(row => row.plateNo === keyword)
    if (!manual && exact) choose(exact)
    else showMatches.value = true
  } finally {
    if (seq === serial) loading.value = false
  }
}
const live = computed(() => !matched.value && plate.value === (props.lane.plateNo || ''))
const visit = computed(() => matched.value || (live.value && props.lane.plateNo
  ? props.records.find(r => r.plateNo === props.lane.plateNo && r.entryAt === props.lane.entryAt) : undefined))
const entryAt = computed(() => live.value ? props.lane.entryAt : matched.value?.entryAt)
const colors: Record<string,string> = { BLUE:'蓝色',GREEN:'绿色',YELLOW:'黄色',WHITE:'白色',BLACK:'黑色' }
const types: Record<string,string> = { TEMPORARY:'临时车',MONTHLY:'月租车',FREE:'免费车',BLACKLIST:'黑名单',VIP:'贵宾车' }
const color = computed(() => {
  const value = String((live.value && props.lane.plateColor) || visit.value?.plateColor || '')
  return colors[value.toUpperCase()] || (value && value !== 'null' ? value : '—')
})
const category = computed(() => String((live.value && props.lane.vehicleType) || visit.value?.vehicleType || ''))
const vehicle = computed(() => types[category.value] || '—')
const freeReason = computed(() => ['FREE','MONTHLY'].includes(category.value) && !due.value ? vehicle.value : '—')
const due = computed(() => live.value ? props.lane.dueCents : undefined)
const paid = computed(() => live.value ? props.lane.paidCents : undefined)
const total = computed(() => due.value == null ? null : due.value + (paid.value || 0) + (props.lane.discountCents || 0))
const canUse=checkPermi(['parking:coupon:use'])
const couponOpen=ref(false),code=ref(''),submitting=ref(false)
const choices=ref<{code:string;name:string;amount?:number}[]>([])
const quote=ref<{original:number;discount:number;net:number}>()
let requestId=''
watch(code,()=>{quote.value=undefined;requestId=generateUUID()})
watch(due,()=>{couponOpen.value=false;quote.value=undefined})
async function openCoupon(){
  code.value='';quote.value=undefined;choices.value=[]
  busy.value=true;couponOpen.value=true
  choices.value=await request.get({url:'/parking/coupon/options',params:{projectId:props.projectId,plate:props.lane.plateNo}})
}
async function applyCoupon(){
  if(submitting.value || !live.value || !couponOpen.value)return
  const {passageId,orderId,plateNo}=props.lane
  const data={projectId:props.projectId,orderId,passageId,plate:plateNo,due:due.value,code:code.value.trim(),requestId}
  submitting.value=true
  try{
    if(!quote.value){
      const result=await request.post<{original:number;discount:number;net:number}>({url:'/parking/coupon/preview',data})
      if(requestId===data.requestId && couponOpen.value)quote.value=result
      return
    }
    await request.post({url:'/parking/coupon/apply',data})
    ElMessage.success('优惠已锁定，结算后核销')
    couponOpen.value=false
    emit('discount')
  }finally{submitting.value=false}
}
const status = computed(() => !live.value ? (matched.value ? '在场核对' : '待匹配')
  : props.lane.orderStatus === 'PAID' ? '已付款' : props.lane.orderStatus === 'UNPAID' ? '待付款'
  : props.lane.plateNo ? '暂无账单' : '等待识别')
const time = (value: LedgerRow[string]) => value && typeof value !== 'boolean' ? eventTime(value) : '—'
const money = (cents?: number | null) => deskMoney(cents, props.digits, false)
const duration = computed(() => {
  const seconds = props.lane.elapsedSeconds
  if (!live.value || seconds == null || seconds < 0) return '—'
  const mins = Math.floor(seconds / 60)
  const hours = Math.floor(mins / 60)
  return (hours ? hours + '小时' : '') + (!hours || mins % 60 ? mins % 60 + '分钟' : '')
})
</script>
<style scoped>
.charge {
  container-type: inline-size;
  --teal: #087e79;
  min-height: 298px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 18px;
  color: var(--teal);
  font-variant-numeric: tabular-nums;
}
.columns {
  display: grid;
  grid-template-columns: minmax(0, 1.36fr) minmax(0, 1fr);
  gap: 4cqw;
  font-size: clamp(12px, 2.35cqw, 16px);
  flex: 1;
}
.fields { display: grid; grid-template-rows: repeat(6,minmax(24px,1fr)); gap: 4px; }
.field,.lookup,.controls,.bill,.extra,.match-head,.matches button { display:flex; align-items:center; }
.field { white-space: nowrap; min-width: 0; }
.field > b, label { flex:none; font-weight: 650; margin-right: .28em; }
.field > input { margin: 0 7px 0 0; }
.lookup,.box,.lookup input { min-width: 0; flex:1; }
.lookup { gap: 3px; }
.lookup input,.box,.lookup button { height:clamp(24px,5cqw,35px); box-sizing:border-box; }
.lookup input,.box {
  color:#24393e; border:1px solid #dce5e6; border-radius:4px;
  padding:0 6px; background:white; font:inherit;
}
.lookup input { width:0; text-transform: uppercase; }
.lookup input:focus { outline: 1px solid var(--teal); }
.box { display:flex; align-items:center; overflow:hidden; }
.muted { color:#70848a; }
.box.muted { background:#f6f9fa; }
button { font:inherit; cursor:pointer; color:inherit; border:1px solid currentColor; border-radius:4px; background:white; padding:0 6px; }
.lookup button { display:grid; place-items:center; font-size:.88em; font-weight:600; }
button:not(:disabled):hover { background:#eaf7f6; }
button:disabled { cursor:not-allowed; }
.bill { gap:5px; border:0; padding:0; }
.bill :deep(svg) { color:#168cd9; }
.controls { gap:5px; flex-wrap:wrap; font-size:clamp(12px,2cqw,14px); }
.controls button { font-weight:600; height:clamp(25px,5cqw,32px); padding:0 1.5cqw; }
.controls button:disabled { opacity:.48; }
.missing { color:#c45b0a; }
.cash { background:#e4f6f3; }

.voice { color:#047cc8; }
.free { color:#178541; }
.cancel { color:#c44823; }
.bill-info { display:grid; gap:7px; }
.extra { flex-wrap:wrap; gap:6px; }
.matches { max-height:230px; overflow:auto; }
.matches button,.match-head { width:100%; justify-content:space-between; border:0; padding:7px 2px; font-size:12px; }
.match-head { color:#087e79; font-weight:bold; }
@container (max-width:430px) {
  .columns { gap:8px; grid-template-columns:minmax(0,1.3fr) minmax(0,1fr); }
  .lookup button { padding:0 3px; }
  .controls button { padding:0 4px; }
}
@container (max-width:395px) {
  .columns { grid-template-columns:1fr; }
}
</style>

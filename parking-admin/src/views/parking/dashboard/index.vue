<template>
  <section class="overview">
    <header class="overview-head">
      <div>
        <h1>运营总览</h1>
        <p>查看授权停车场的收费、车流和设备状态</p>
      </div>
      <div v-if="authorized" class="scope">
        <ProjectSelect v-model="projectId" :projects="projects" placeholder="全部项目" class="w-200px" @change="load" />
        <el-button :loading="loading" @click="load"><Icon icon="ep:refresh" class="mr-5px" />刷新</el-button>
      </div>
    </header>
    <el-empty v-if="!authorized" description="当前账号暂无查看停车运营总览的权限" />
    <template v-else>
      <div class="metrics" v-loading="loading">
        <div v-for="item in metrics" :key="item.key" class="metric" :class="item.tone">
          <div class="metric-head"><span>{{ item.label }}</span><Icon :icon="item.icon" /></div>
          <strong>{{ showMetric(item.key) }}</strong>
        </div>
      </div>
      <div class="overview-grid">
        <div class="overview-card">
          <header><h2>近 7 日收费趋势</h2><span>单位 元</span></header>
          <Echart v-if="data?.trend.length" :options="revenueChart" :height="250" />
          <el-empty v-else description="暂无收费趋势" :image-size="72" />
        </div>
        <div class="overview-card">
          <header><h2>近 7 日车流趋势</h2><span>单位 辆</span></header>
          <Echart v-if="data?.trend.length" :options="trafficChart" :height="250" />
          <el-empty v-else description="暂无车流趋势" :image-size="72" />
        </div>
      </div>
      <div class="overview-grid">
        <div class="overview-card">
          <header><h2>项目收入与设备</h2><span>按今日实收排序</span></header>
          <el-table :data="data?.projects || []" empty-text="暂无授权项目" max-height="315">
            <el-table-column prop="name" label="项目" min-width="120" show-overflow-tooltip />
            <el-table-column label="实收" width="106" align="right"><template #default="{ row }">{{ yuan(row.values.realCents) }}</template></el-table-column>
            <el-table-column label="模拟" width="106" align="right"><template #default="{ row }">{{ yuan(row.values.mockCents) }}</template></el-table-column>
            <el-table-column label="设备" width="100">
              <template #default="{ row }"><span class="up">{{ row.values.online }} 在线</span> <span class="down ml-5px">{{ row.values.offline }} 离线</span></template>
            </el-table-column>
          </el-table>
        </div>
        <div class="overview-card">
          <header><h2>最新通行</h2></header>
          <el-table :data="data?.latestPassage || []" empty-text="暂无确认通行" max-height="315">
            <el-table-column prop="plateNo" label="车牌" min-width="105" />
            <el-table-column prop="projectName" label="项目" min-width="125" show-overflow-tooltip />
            <el-table-column label="方向" width="68"><template #default="{ row }">{{ row.direction === 'ENTRY' ? '入场' : '离场' }}</template></el-table-column>
            <el-table-column label="时间" width="164"><template #default="{ row }">{{ eventTime(row.occurredAt) }}</template></el-table-column>
          </el-table>
        </div>
      </div>
      <div class="overview-card">
        <header><h2>最新设备告警</h2></header>
        <el-table :data="data?.alarms || []" empty-text="暂无设备告警">
          <el-table-column prop="deviceName" label="设备" min-width="160" />
          <el-table-column prop="detail" label="告警内容" min-width="200" />
          <el-table-column label="发生时间" width="185"><template #default="{ row }">{{ eventTime(row.occurredAt) }}</template></el-table-column>
        </el-table>
      </div>
    </template>
  </section>
</template>
<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import { projectOptions } from '@/api/parking/catalog'
import type { CatalogItem } from '@/api/parking/catalog'
import { overview } from '@/api/parking/operations'
import type { Overview, Totals } from '@/api/parking/operations'
import { eventTime } from '@/api/parking/devices'
import { yuan } from '@/api/parking/ledger'
import { checkPermi } from '@/utils/permission'
import ProjectSelect from '../components/ProjectSelect.vue'
import { useParkingRealtime } from '../components/useParkingRealtime'

defineOptions({ name: 'ParkingDashboard' })
const projects = ref<CatalogItem[]>([])
const projectId = ref<number>()
const data = ref<Overview>()
const loading = ref(false)
const authorized = computed(() => checkPermi(['parking:dashboard:query']))
const metrics: Array<{ key: keyof Totals; label: string; icon: string; tone?: string }> = [
  { key: 'realCents', label: '今日实收', icon: 'ep:wallet', tone: 'metric-blue' },
  { key: 'receivableCents', label: '今日应收', icon: 'ep:document' },
  { key: 'mockCents', label: '今日模拟收款', icon: 'ep:coin' },
  { key: 'entries', label: '今日入场', icon: 'ep:arrow-right-bold' },
  { key: 'exits', label: '今日出场', icon: 'ep:arrow-left-bold' },
  { key: 'present', label: '当前在场', icon: 'ep:van' },
  { key: 'monthly', label: '有效月租车辆', icon: 'ep:calendar' },
  { key: 'online', label: '在线设备', icon: 'ep:connection', tone: 'up' },
  { key: 'offline', label: '离线设备', icon: 'ep:warning', tone: 'down' },
  { key: 'exceptions', label: '待处理异常', icon: 'ep:bell' },
  { key: 'unpaid', label: '待支付订单', icon: 'ep:tickets' }
]
let request = 0
function showMetric(key: keyof Totals) {
  const value = data.value?.totals[key]
  return key.endsWith('Cents') ? yuan(value) : value?.toLocaleString('zh-CN') ?? '—'
}

async function load() {
  if (!authorized.value) return
  const current = ++request
  loading.value = !data.value
  try {
    const result = await overview(projectId.value)
    if (current === request) data.value = result
  } finally {
    if (current === request) loading.value = false
  }
}

function lineChart(legend: string[], values: number[][], line = true): EChartsOption {
  return {
    color: ['#2265b7', '#36a799', '#8aa4ce'],
    tooltip: { trigger: 'axis' },
    legend: { data: legend, bottom: 0 },
    grid: { left: 46, right: 18, top: 15, bottom: 54 },
    xAxis: { type: 'category', data: data.value?.trend.map((point) => point.date.slice(5)) ?? [] },
    yAxis: { type: 'value', minInterval: line ? 0 : 1, splitLine: { lineStyle: { color: '#e9eef6' } } },
    series: legend.map((name, index) => line
      ? { name, data: values[index], type: 'line', smooth: true, showSymbol: false }
      : { name, data: values[index], type: 'bar', barMaxWidth: 20 })
  }
}

const revenueChart = computed(() => {
  const trend = data.value?.trend ?? []
  return lineChart(['实收','模拟','应收'], [trend.map((p) => p.values.realCents / 100),
    trend.map((p) => p.values.mockCents / 100), trend.map((p) => p.values.receivableCents / 100)])
})
const trafficChart = computed(() => {
  const trend = data.value?.trend ?? []
  return lineChart(['入场','出场'], [trend.map((p) => p.values.entries), trend.map((p) => p.values.exits)], false)
})

useParkingRealtime(projectId, load)
onMounted(async () => {
  if (!authorized.value) return
  projects.value = await projectOptions()
  await load()
})
</script>
<style scoped>
.overview { display: grid; gap: 16px; }
.overview-head, .overview-card header, .metric-head, .scope { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.overview-head { margin: 6px 0 2px; }
h1 { margin: 0; font-size: 28px; font-weight: 650; }
h2 { margin: 0; font-size: 16px; font-weight: 650; }
p { color: var(--el-text-color-secondary); margin: 7px 0 0; }
.metrics { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: 12px; }
.metric, .overview-card { background: var(--el-bg-color); border: 1px solid var(--el-border-color-lighter); border-radius: 8px; }
.metric { padding: 14px 15px; min-height: 87px; }
.metric strong { display: block; margin-top: 9px; font-size: clamp(19px, 1.6vw, 27px); line-height: 1; font-variant-numeric: tabular-nums; }
.metric-head, .overview-card header span { color: var(--el-text-color-secondary); font-size: 13px; }
.metric-blue { border-color: #b7cdeb; color: #164d91; }
.up { color: #16845e; }
.down { color: #b7484c; }
.overview-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(500px, 100%), 1fr)); gap: 16px; }
.overview-card { min-width: 0; padding: 16px; }
.overview-card header { margin-bottom: 10px; }
@media (max-width: 1100px) { .metrics { grid-template-columns: repeat(4, minmax(0, 1fr)); } }
@media (max-width: 820px) { .overview-grid { grid-template-columns: 1fr; } .metrics { grid-template-columns: repeat(3, minmax(0, 1fr)); } .overview-head { flex-wrap: wrap; } }
@media (max-width: 510px) { .metrics { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
</style>

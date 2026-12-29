<template>
  <ContentWrap>
    <h1>月租车续费记录</h1>
    <el-form inline @submit.prevent="search">
      <el-form-item label="停车场">
        <ProjectSelect v-model="projectId" :projects="projects" placeholder="选择停车场" class="w-200px" @change="search" />
      </el-form-item>
      <el-form-item label="车牌号">
        <PlateInput v-model.trim="plate" clearable maxlength="24" placeholder="请输入车牌" @clear="search" />
      </el-form-item>
      <el-form-item label="续费时间">
        <el-date-picker v-model="range" type="datetimerange" value-format="YYYY-MM-DD HH:mm:ss"
          :default-time="defaultTime" start-placeholder="开始时间" end-placeholder="结束时间" range-separator="至" />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" native-type="submit" :disabled="!projectId"><Icon icon="ep:search" class="mr-5px" />查询</el-button>
        <el-button @click="reset">重置</el-button>
        <el-button v-if="checkPermi(['parking:monthly-renewal:export'])" type="success" plain
          :disabled="!projectId" :loading="exporting" @click="exportAll">
          <Icon icon="ep:download" class="mr-5px" />导出 Excel
        </el-button>
      </el-form-item>
    </el-form>
    <p>按停车场当地的续费操作时间查询。输入任一关联车牌即可查到整笔续费，导出包含全部匹配记录。</p>
    <el-table class="renewal-list" border show-overflow-tooltip v-loading="loading" :data="rows" row-key="id" :empty-text="projectId ? '暂无符合条件的续费记录' : '请选择停车场'">
      <el-table-column label="车牌号" prop="plateNo" fixed min-width="84" />
      <el-table-column label="续费时间" min-width="98">
        <template #default="{ row }"><span :title="row.createdAt">{{ displayTime(row.createdAt) }}</span></template>
      </el-table-column>
      <el-table-column label="收费套餐" prop="packageName" min-width="62" />
      <el-table-column label="车位数" prop="spaceCount" min-width="52" />
      <el-table-column v-for="item in amounts" :key="item.key" :label="item.label" min-width="68" align="right">
        <template #default="{ row }">{{ yuan(row[item.key]) }}</template>
      </el-table-column>
      <el-table-column label="原开始时间" min-width="98">
        <template #default="{ row }"><span :title="row.previousStart">{{ displayTime(row.previousStart) }}</span></template>
      </el-table-column>
      <el-table-column label="原到期时间" min-width="98">
        <template #default="{ row }"><span :title="row.previousEnd">{{ displayTime(row.previousEnd) }}</span></template>
      </el-table-column>
      <el-table-column label="续费起算时间" min-width="98">
        <template #default="{ row }"><span :title="row.startsAt">{{ displayTime(row.startsAt) }}</span></template>
      </el-table-column>
      <el-table-column label="续费后到期时间" min-width="98">
        <template #default="{ row }"><span :title="row.endsAt">{{ displayTime(row.endsAt) }}</span></template>
      </el-table-column>
      <el-table-column label="操作员编号" prop="operatorId" min-width="76" />
    </el-table>
    <Pagination v-model:page="pageNo" v-model:limit="pageSize" :total="total" @pagination="load" />
  </ContentWrap>
</template>

<script setup lang="ts">
import PlateInput from '@/components/PlateInput/index.vue'
import { useWindowSize } from '@vueuse/core'
import ProjectSelect from '../components/ProjectSelect.vue'
import { projectOptions, type CatalogItem } from '@/api/parking/catalog'
import { yuan } from '@/api/parking/ledger'
import { checkPermi } from '@/utils/permission'
import request from '@/config/axios'
import download from '@/utils/download'

defineOptions({ name: 'ParkingMonthlyRenewal' })
interface Renewal {
  id: number
  plateNo: string
  createdAt: string
  packageName: string
  spaceCount: number
  unitCents: number | null
  dueCents: number
  paidCents: number
  previousStart: string
  previousEnd: string
  startsAt: string
  endsAt: string
  operatorId: number
}
const { width: windowWidth } = useWindowSize()
function displayTime(value: string) {
  return value && windowWidth.value < 1400 ? value.replace(/^\d{4}-/, '') : value || '—'
}
const amounts = [
  { key: 'unitCents', label: '套餐单价' },
  { key: 'dueCents', label: '应付金额' },
  { key: 'paidCents', label: '支付金额' }
]
const base = '/parking/monthly-renewal'
const defaultTime = [new Date(2000, 0, 1), new Date(2000, 0, 1, 23, 59, 59)]
const projects = ref<CatalogItem[]>([])
const projectId = ref<number>()
const plate = ref('')
const range = ref<string[] | null>(null)
const filters = () => ({ projectId: projectId.value, plate: plate.value || undefined,
  from: range.value?.[0], to: range.value?.[1] })
let applied = filters()
const pageNo = ref(1)
const pageSize = ref(10)
const total = ref(0)
const rows = ref<Renewal[]>([])
const loading = ref(false)
const exporting = ref(false)
let sequence = 0
async function load() {
  const current = ++sequence
  rows.value = []
  loading.value = !!applied.projectId
  if (!applied.projectId) return
  try {
    const result = await request.get<{ list: Renewal[]; total: number }>({
      url: base + '/page', params: { ...applied, pageNo: pageNo.value, pageSize: pageSize.value }
    })
    if (current === sequence) {
      rows.value = result.list
      total.value = result.total
    }
  } finally {
    if (current === sequence) loading.value = false
  }
}
function search() {
  applied = filters()
  pageNo.value = 1
  total.value = 0
  return load()
}
function reset() {
  plate.value = ''
  range.value = null
  search()
}
async function exportAll() {
  if (!projectId.value || exporting.value) return
  const name = projects.value.find(p => p.id === projectId.value)?.name || String(projectId.value)
  exporting.value = true
  try {
    const file = await request.download<Blob>({ url: base + '/export', params: filters(), timeout: 90000 })
    download.file(file, '月租车续费记录-' + name + '-' + Date.now() + '.xlsx',
      'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')
  } finally {
    exporting.value = false
  }
}
onMounted(async () => {
  projects.value = await projectOptions()
  projectId.value = projects.value[0]?.id
  await search()
})
onActivated(() => { if (applied.projectId) load() })
</script>

<style scoped>
.renewal-list { font-size: 12px; --el-table-header-bg-color: var(--el-fill-color); --el-table-header-text-color: var(--el-text-color-primary); }
.renewal-list :deep(.cell) { padding-inline: 4px; line-height: 22px; white-space: nowrap; }
h1 { font-size: 22px; margin: 0 0 20px; }
p { color: var(--el-text-color-secondary); margin: 0 0 14px; }
</style>

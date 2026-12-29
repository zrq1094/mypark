<template>
  <ContentWrap>
    <div class="toolbar">
      <h1>月租车收费规则</h1>
      <ProjectSelect v-model="projectId" :projects="projects" placeholder="选择停车场" class="w-240px" @change="load" />
    </div>
    <p>按车位设置套餐单价。应付金额 = 套餐单价 × 车位数，同一车位绑定多个车牌只计费一次。自定义套餐在登记或续费时填写起止时间和整笔应付金额。</p>
    <el-table v-loading="loading" :data="rows" row-key="vehicleTypeId"
      :empty-text="projectId ? '请先在车辆类型中新增月租车类型' : '请选择停车场'">
      <el-table-column label="车辆类型" prop="name" min-width="150" />
      <el-table-column v-for="term in terms" :key="term.key" :label="term.label + '（' + term.months + '个月）'"
        min-width="125" align="right">
        <template #default="{ row }">
          <span :class="{ muted: row[term.key] == null }">{{ row[term.key] == null ? '未设置' : yuan(row[term.key]) }}</span>
        </template>
      </el-table-column>
      <el-table-column v-if="canWrite" label="操作" width="94" align="center" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="open(row)">设置价格</el-button>
        </template>
      </el-table-column>
    </el-table>
  </ContentWrap>
  <Dialog v-model="visible" title="设置套餐价格" width="min(520px, 95vw)" :fullscreen="false">
    <strong>{{ projects.find(p => p.id === projectId)?.name }} · {{ current?.name }}</strong>
    <p>填写每个车位的套餐总价。留空停用该套餐，填 0 表示免费。调价不影响已登记的月租。</p>
    <el-form label-width="150px" :disabled="saving" @submit.prevent="save">
      <el-form-item v-for="term in terms" :key="term.key" :label="term.label + '（' + term.months + '个月）'">
        <el-input-number v-model="prices[term.key]" :controls="false" :min="0" :max="999999999.99"
          :precision="2" :step="0.01" placeholder="未设置" class="mr-10px" /> 元 / 车位
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="save">保存</el-button>
    </template>
  </Dialog>
</template>

<script setup lang="ts">
import ProjectSelect from '../components/ProjectSelect.vue'
import { projectOptions, type CatalogItem } from '@/api/parking/catalog'
import { terms, listMonthlyRates, saveMonthlyRate, type MonthlyRate, type PriceKey } from '@/api/parking/monthlyRate'
import { yuan } from '@/api/parking/ledger'
import { checkPermi } from '@/utils/permission'

defineOptions({ name: 'ParkingMonthlyRate' })
const message = useMessage()
const canWrite = computed(() => checkPermi(['parking:monthly-rate:write']))
const projects = ref<CatalogItem[]>([])
const projectId = ref<number>()
const rows = ref<MonthlyRate[]>([])
const current = ref<MonthlyRate>()
const prices = reactive<Partial<Record<PriceKey, number>>>({})
const visible = ref(false)
const saving = ref(false)
const loading = ref(false)
let sequence = 0
async function load() {
  const key = ++sequence
  rows.value = []
  loading.value = !!projectId.value
  if (!projectId.value) return
  try {
    const data = await listMonthlyRates(projectId.value)
    if (key === sequence) rows.value = data
  } finally {
    if (key === sequence) loading.value = false
  }
}
function open(row: MonthlyRate) {
  current.value = row
  for (const { key } of terms) prices[key] = row[key] == null ? undefined : row[key] / 100
  visible.value = true
}
async function save() {
  if (saving.value || !projectId.value || !current.value) return
  const cents = {} as Record<PriceKey, number | null>
  for (const { key } of terms) {
    const price = prices[key]
    cents[key] = price == null ? null : Math.round(price * 100)
  }
  saving.value = true
  try {
    await saveMonthlyRate(projectId.value, current.value.vehicleTypeId, cents)
    visible.value = false
    message.success('套餐价格已保存')
    await load()
  } finally {
    saving.value = false
  }
}
onMounted(async () => {
  projects.value = await projectOptions()
  projectId.value = projects.value[0]?.id
  await load()
})
</script>

<style scoped>
.toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: 16px; }
h1 { font-size: 22px; margin: 0 auto 0 0; }
p, .muted { color: var(--el-text-color-secondary); line-height: 1.7; }
</style>

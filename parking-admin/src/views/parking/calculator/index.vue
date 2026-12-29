<template>
  <section>
    <h1 class="text-25px mt-0">计费模拟</h1>
    <ContentWrap>
      <el-form label-width="110px" @submit.prevent="calculate">
        <el-form-item label="项目" required>
          <ProjectSelect v-model="id" :projects="projects" placeholder="选择停车场" class="w-250px" />
        </el-form-item>
        <el-form-item label="入场时间" required><el-date-picker v-model="entry" type="datetime" /></el-form-item>
        <el-form-item label="计费截止" required><el-date-picker v-model="cutoff" type="datetime" /></el-form-item>
        <el-form-item label="已付（元）"><el-input-number v-model="paid" :min="0" :precision="2" :step="0.01" /></el-form-item>
        <el-form-item label="优惠（元）"><el-input-number v-model="discount" :min="0" :precision="2" :step="0.01" /></el-form-item>
        <el-form-item label="免收车辆"><el-switch v-model="exempt" /></el-form-item>
        <el-form-item><el-button type="primary" native-type="submit" :loading="loading">计算</el-button></el-form-item>
      </el-form>
      <el-descriptions v-if="quote" :column="3" border>
        <el-descriptions-item label="原始应收">{{ yuan(quote.originalCents) }}</el-descriptions-item>
        <el-descriptions-item label="优惠">{{ yuan(quote.discountCents) }}</el-descriptions-item>
        <el-descriptions-item label="实际待收"><strong class="text-20px">{{ yuan(quote.dueCents) }}</strong></el-descriptions-item>
        <el-descriptions-item label="停车时长">{{ minutes(quote.durationSeconds) }}</el-descriptions-item>
        <el-descriptions-item label="计费时长">{{ minutes(quote.billableSeconds) }}</el-descriptions-item>
        <el-descriptions-item label="规则版本">{{ quote.ruleVersion }}</el-descriptions-item>
      </el-descriptions>
    </ContentWrap>
  </section>
</template>
<script setup lang="ts">
import { projectOptions } from '@/api/parking/catalog'
import type { CatalogItem } from '@/api/parking/catalog'
import { calculateParking, yuan, minutes, toCents } from '@/api/parking/ledger'
import type { BillingQuote } from '@/api/parking/ledger'
import ProjectSelect from '../components/ProjectSelect.vue'

defineOptions({ name: 'ParkingCalculator' })
const projects = ref<CatalogItem[]>([])
const id = ref<number>()
const entry = ref(new Date(Date.now() - 3600000))
const cutoff = ref(new Date())
const paid = ref(0)
const discount = ref(0)
const exempt = ref(false)
const loading = ref(false)
const quote = ref<BillingQuote>()
async function calculate() {
  if (!id.value || !entry.value || !cutoff.value) return
  loading.value = true
  quote.value = undefined
  try {
    quote.value = await calculateParking({
      projectId: id.value, entryAt: entry.value.toISOString(), cutoffAt: cutoff.value.toISOString(),
      paidCents: toCents(paid.value ?? 0), discountCents: toCents(discount.value ?? 0), exempt: exempt.value
    })
  } finally { loading.value = false }
}
onMounted(async () => {
  projects.value = await projectOptions()
  id.value = projects.value.find((project) => project.code === 'MR-DEMO')?.id ?? projects.value[0]?.id
})
</script>

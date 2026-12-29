<template>
  <ContentWrap>
    <div class="toolbar">
      <h1>车辆类型</h1>
      <el-button v-if="can('create')" type="primary" @click="open()"><Icon icon="ep:plus" />新增</el-button>
    </div>
    <el-table v-loading="loading" :data="items" row-key="id">
      <el-table-column label="车牌类型名称" prop="name" min-width="132" />
      <el-table-column label="车牌分类" min-width="105">
        <template #default="{ row }">
          <el-tag :type="row.category === 'MONTHLY' ? 'success' : 'info'">{{ category(row.category)?.label }}</el-tag>
        </template>
      </el-table-column>
      <!-- <el-table-column label="分类代码" prop="typeCode" width="120" /> -->
      <el-table-column label="收费规则" min-width="160">
        <template #default="{ row }">
          <div v-for="line in ruleLabels(row)" :key="line">{{ line }}</div>
        </template>
      </el-table-column>
      <el-table-column label="屏显车牌类型名称" min-width="160">
        <template #default="{ row }">{{ row.displayName || '默认' }}</template>
      </el-table-column>
      <el-table-column label="入口语音" min-width="140" show-overflow-tooltip>
        <template #default="{ row }">{{ row.entryVoice || '默认' }}</template>
      </el-table-column>
      <el-table-column label="出口语音" min-width="140" show-overflow-tooltip>
        <template #default="{ row }">{{ row.exitVoice || '默认' }}</template>
      </el-table-column>
      <el-table-column v-if="can('update') || can('delete')" label="操作" width="140" fixed="right">
        <template #default="{ row }">
          <el-button v-if="can('update')" link type="primary" @click="open(row)">编辑</el-button>
          <el-button v-if="can('delete')" link type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>
  </ContentWrap>
  <Dialog v-model="visible" :title="draft.id ? '编辑车辆类型' : '新增车辆类型'" width="560px">
    <el-form label-width="145px" @submit.prevent>
      <el-form-item label="车牌类型名称" required>
        <el-input v-model="draft.name" maxlength="64" placeholder="请输入车牌类型名称" />
      </el-form-item>
      <el-form-item label="车牌分类" required>
        <el-select v-model="draft.category" @change="changeCategory">
          <el-option v-for="item in categories" :key="item.key" :label="item.label" :value="item.key" />
        </el-select>
      </el-form-item>
      <el-form-item label="分类代码" required>
        <el-select v-model="draft.typeCode">
          <el-option v-for="(code, index) in current?.codes" :key="code" :value="code"
            :label="code + ' · ' + current?.label + ((current?.codes.length ?? 0) > 1 ? 'ABCDEFGH'[index] : '')" />
        </el-select>
        <small v-if="current">{{ current.label }}代码 {{ current.codes.join('、') }}，默认 {{ current.codes[0] }}</small>
      </el-form-item>
      <el-form-item :label="draft.category === 'MONTHLY' ? '过期收费规则' : '收费规则'">
        <div v-for="park in parks" :key="park.projectId" class="rate-row">
          <span v-if="parks.length > 1">{{ park.name }}</span>
          <el-select v-model="choices[park.projectId]" filterable placeholder="请选择收费规则">
            <el-option label="车场默认规则" :value="0" />
            <el-option v-for="rate in park.rules" :key="rate.id" :label="rate.name" :value="rate.id" />
          </el-select>
        </div>
        <small v-if="!parks.length">暂无可配置的车场</small>
        <small v-else-if="draft.category === 'MONTHLY'">月卡有效期内免费，过期后按所选规则计费。</small>
      </el-form-item>
      <el-form-item label="屏显车牌类型名称">
        <el-select v-model="displayMode" @change="changeDisplay">
          <el-option label="默认" value="default" />
          <el-option v-for="label in labels" :key="label" :label="label" :value="label" />
          <el-option label="自定义" value="custom" />
        </el-select>
        <el-input v-if="displayMode === 'custom'" v-model="draft.displayName" style="margin-top: 8px"
          placeholder="请输入屏显名称" maxlength="32" show-word-limit />
      </el-form-item>
      <el-form-item label="入口语音">
        <el-input v-model="draft.entryVoice" placeholder="例如：欢迎回家" maxlength="16" show-word-limit clearable />
      </el-form-item>
      <el-form-item label="出口语音">
        <el-input v-model="draft.exitVoice" placeholder="例如：祝您一路平安" maxlength="16" show-word-limit clearable />
        <small>语音文字同步显示，留空沿用默认提示。缴费、禁行等提示优先。方控自定义播报需万能语音模块。</small>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="save">保存</el-button>
    </template>
  </Dialog>
</template>

<script setup lang="ts">
import { getRateOptions, type RateOptions, getVehicleTypes, saveVehicleType, deleteVehicleType, type Category, type VehicleType } from '@/api/parking/vehicleType'
import { checkPermi } from '@/utils/permission'

defineOptions({ name: 'ParkingVehicleType' })
const message = useMessage()
const can = (action: string) => checkPermi(['parking:vehicle-type:' + action])
const items = ref<VehicleType[]>([])
const categories = ref<Category[]>([])
const category = (key: string) => categories.value.find(item => item.key === key)
const options = ref<RateOptions>({ rates: [], bindings: [] })
const choices = ref<Record<number, number>>({})
const parks = computed(() => {
  const map = new Map<number, { projectId: number; name: string; rules: { id: number; name: string }[] }>()
  for (const rate of options.value.rates) {
    if (!map.has(rate.projectId)) map.set(rate.projectId, { projectId: rate.projectId, name: rate.parkName, rules: [] })
    if (rate.ruleId) map.get(rate.projectId)!.rules.push({ id: rate.ruleId, name: rate.ruleName ?? '' })
  }
  return Array.from(map.values())
})
function linked(typeId: number | undefined, projectId: number) {
  return options.value.bindings.find(b => b.typeId === typeId && b.projectId === projectId)?.ruleId ?? 0
}
function ruleLabels(row: VehicleType) {
  const prefix = row.category === 'MONTHLY' ? '过期按' : ''
  const lines = parks.value.flatMap(park => {
    const id = linked(row.id, park.projectId)
    if (!id) return []
    const name = park.rules.find(rate => rate.id === id)?.name ?? '规则已停用'
    return [(parks.value.length > 1 ? park.name + ' · ' : '') + prefix + name]
  })
  return lines.length ? lines : [prefix + '车场默认规则']
}
const visible = ref(false)
const saving = ref(false)
const loading = ref(false)
const empty = (): VehicleType => ({ name: '', category: 'TEMPORARY', typeCode: 3651, displayName: '', entryVoice: '', exitVoice: '' })
const draft = ref(empty())
const labels = computed(() => [...categories.value.map(item => item.label), '业主车', '贵宾车'])
const displayMode = ref('default')
function changeDisplay(mode: string) {
  draft.value.displayName = labels.value.includes(mode) ? mode : ''
}
const current = computed(() => category(draft.value.category))

async function load() {
  loading.value = true
  try {
    const [data, rates] = await Promise.all([getVehicleTypes(), getRateOptions()])
    options.value = rates
    items.value = data.items
    categories.value = data.categories
  } finally {
    loading.value = false
  }
}
function open(item?: VehicleType) {
  draft.value = item ? { ...item } : empty()
  const label = draft.value.displayName
  displayMode.value = !label ? 'default' : labels.value.includes(label) ? label : 'custom'
  choices.value = Object.fromEntries(parks.value.map(park => [park.projectId, linked(item?.id, park.projectId)]))
  visible.value = true
}
function changeCategory() {
  if (current.value) draft.value.typeCode = current.value.codes[0]

}
async function save() {
  if (!draft.value.name.trim()) return message.warning('请输入车牌类型名称')
  if (displayMode.value === 'custom' && !draft.value.displayName?.trim()) return message.warning('请输入自定义屏显名称')
  if ((draft.value.displayName?.length ?? 0) > 32) return message.warning('屏显名称最多 32 个字符')
  saving.value = true
  try {
    const bindings = parks.value
      .filter(park => choices.value[park.projectId] !== linked(draft.value.id, park.projectId))
      .map(park => ({ projectId: park.projectId, ruleId: choices.value[park.projectId] || null }))
    await saveVehicleType({ ...draft.value, bindings })
    visible.value = false
    message.success('保存成功')
    await load()
  } finally {
    saving.value = false
  }
}
async function remove(row: VehicleType) {
  if (!row?.id) return
  try { await message.confirm('确定删除车辆类型「' + row.name + '」吗？') } catch { return }
  await deleteVehicleType(row.id)

  message.success('删除成功')
  await load()
}
onMounted(load)
</script>

<style scoped>
.rate-row { width: 100%; margin-bottom: 5px; }
.toolbar { display: flex; align-items: center; margin-bottom: 18px; }
h1 { margin: 0 auto 0 0; font-size: 22px; }
small { color: var(--el-text-color-secondary); line-height: 20px; margin-top: 5px; }
</style>

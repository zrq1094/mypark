<template>
  <Dialog v-model="visible" :title="'车场设置 · ' + project?.name" width="min(840px, 95vw)" scroll max-height="72vh">
    <nav aria-label="车场设置">
      <button v-for="tab in tabs" :key="tab.id" type="button" :aria-pressed="section === tab.id"
        @click="section = tab.id">{{ tab.label }}</button>
    </nav>
    <el-table v-loading="loading" :data="visibleRows" border row-key="key">
      <el-table-column label="功能类目" min-width="240">
        <template #default="{ row }">
          {{ row.label }}
          <div v-if="row.hint" class="hint">{{ row.hint }}</div>
        </template>
      </el-table-column>
      <el-table-column label="功能方案" min-width="194">
        <template #default="{ row }: { row: Row }">
          <div v-if="values" class="control">
            <div v-if="row.key === 'innerRuleId'" class="inner-fee">
              <el-switch v-model="innerEnabled" active-text="开启" inactive-text="关闭" :disabled="!!saving || !innerLoaded" />
              <template v-if="innerEnabled">
                <el-select v-model="values.innerRuleId" placeholder="请选择内场计费规则" :disabled="!!saving">
                  <el-option v-for="rule in innerRules" :key="rule.id" :value="rule.id" :label="rule.name" />
                </el-select>
                <div v-if="!innerRules.length" class="hint">请先为本车场配置生效的收费规则</div>
                <el-radio-group v-model="collectHere" :disabled="!!saving" aria-label="内场费用收取位置">
                  <el-radio :value="true">内场出口收取</el-radio>
                  <el-radio :value="false">外场出口合并收取</el-radio>
                </el-radio-group>
              </template>
              <span v-if="!innerLoaded && !loading" class="hint">内场设置加载失败，请重新打开</span>
            </div>
            <el-select v-else-if="row.options" :model-value="values[row.key]" @update:model-value="value => updateValue(row.key, value)" :disabled="!!saving">
              <el-option v-for="o in row.options" :key="o.label" :label="o.label" :value="o.value" />
            </el-select>
            <template v-else>
              <el-input-number :model-value="Number(values[row.key])"
                @update:model-value="v => updateValue(row.key, v)" :min="row.min || 0"
                :max="row.max" :precision="0" :disabled="!!saving" controls-position="right" />
              {{ row.unit }}
            </template>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="94" align="center">
        <template #default="{ row }">
          <el-button type="primary" :loading="saving === row.key" :disabled="!values || !!saving"
            @click="save(row.key)">保存</el-button>
        </template>
      </el-table-column>
    </el-table>
  </Dialog>
</template>
<script setup lang="ts">
import { getSettings, getInnerSettings, type InnerRule, saveSetting, type ProjectSettings } from '@/api/parking/settings'
import type { CatalogItem } from '@/api/parking/catalog'

type Form = ProjectSettings & { innerRuleId?: number }
type Key = keyof Form
const innerEnabled = ref(false)
const collectHere = ref(false)
const innerRules = ref<InnerRule[]>([])
const innerLoaded = ref(false)
const tabs = [
  { id: 'gate', label: '通行与车位' },
  { id: 'plate', label: '车牌识别' },
  { id: 'fee', label: '收费设置' }
] as const
type Section = typeof tabs[number]['id']
const section = ref<Section>('gate')
type Row = { section: Section; key: Key; label: string; hint?: string; unit?: string; min?: number; max?: number
  options?: { label: string; value: string | boolean | number }[] }
const toggle = [{ label: '禁用', value: false }, { label: '启用', value: true }]
const rows: Row[] = [
  { section: 'gate', key: 'militaryAuto', label: '军警车是否自动放行', options: toggle, hint: '按军车、武警和警车号牌特征识别，免费进出。仅匹配号牌格式，无法核验身份' },
  { section: 'gate', key: 'zeroAuto', label: '收费 0 元是否自动放行', options: toggle, hint: '关闭后计费为 0 元时需人工确认，月租车和免费车不受影响' },
  { section: 'gate', key: 'temporaryReentry', label: '临时车是否允许重复入场', options: toggle, hint: '允许时沿用原逻辑，重新入场会取消上一笔未付订单并重新计时' },
  { section: 'gate', key: 'fullAuto', label: '车位满位是否自动放行', options: toggle, hint: '启用后满位仍可入场，黑名单及车道管控继续生效' },
  { section: 'gate', key: 'releaseDays', label: '系统自动释放车位', unit: '天', max: 3650, hint: '超期后不再占用车位，保留入场和计费记录。0 表示关闭' },
  { section: 'plate', key: 'province', label: '车场所在的省份或直辖市的简称', hint: '工作台手动录入车牌时默认填入', options: [...'京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼港澳台'].map(value => ({ label: value, value })) },
  { section: 'fee', key: 'innerRuleId', label: '内场是否计费',
    hint: '关闭时外场连续计费。开启后，车辆在内场期间暂停外场计费，离开内场后继续累计外场时间。' },
  { section: 'fee', key: 'overflowMode', label: '一位多车 / 多车位多车',
    hint: '同一月租卡共用车位。全程计费按入场时的类型收费。智能升降级按入场顺序补位，只收补位前的临停费。设置对新入场车辆生效。',
    options: [
      { label: '超额禁止入场', value: 'DENY' },
      { label: '超额全程按临时车计费', value: 'TEMP' },
      { label: '智能升降级', value: 'SMART' }
    ] },
  { section: 'fee', key: 'cancelAllowed', label: '收费框可取消', options: [{ label: '允许取消操作', value: true }, { label: '禁止取消操作', value: false }] },
  { section: 'fee', key: 'moneyDigits', label: '金额小数位数', hint: '工作台保留实际角分，避免少收', options: ['无小数位', '1 位小数', '2 位小数'].map((label, value) => ({ label, value })) },
  { section: 'plate', key: 'otherSeconds', label: '不同车道识别间隔时长', unit: '秒', max: 3600, hint: '同一车牌，0 表示不过滤' },
  { section: 'plate', key: 'sameSeconds', label: '相同车道识别间隔时长', unit: '秒', max: 3600, hint: '同一车牌，0 表示不过滤' },
  { section: 'fee', key: 'recentEnabled', label: '无入场记录查找最近出场记录', options: toggle, hint: '仅对选择“跟随车场设置”的出口生效。启用时按最近出场时间计费，未找到或禁用时禁止通行' },
  { section: 'fee', key: 'recentHours', label: '无入场记录查找最近出场记录的时长范围', unit: '小时', min: 1, max: 87600 },
  { section: 'fee', key: 'debtNotice', label: '车辆登记/延期是否启用费用清缴', options: toggle, hint: '仅提醒未付停车费，仍可办理' }
]
const visibleRows = computed(() => rows.filter(row => row.section === section.value))
const message = useMessage()
const project = ref<CatalogItem>()
const visible = ref(false)
const loading = ref(false)
const saving = ref<Key>()
const values = ref<Form>()
function updateValue(key: Key, value: Form[Key] | undefined) {
  if (values.value && value != null) Object.assign(values.value, { [key]: value })
}
let sequence = 0
async function open(item: CatalogItem) {
  const token = ++sequence
  section.value = 'gate'
  project.value = item
  visible.value = loading.value = true
  values.value = undefined
  innerLoaded.value = innerEnabled.value = false
  try {
    const data = await getSettings(item.id)
    if (sequence !== token) return
    values.value = data
    const inner = await getInnerSettings(item.id)
    if (sequence !== token) return
    innerRules.value = inner.rules
    innerEnabled.value = !!inner.ruleId
    collectHere.value = inner.collectHere
    values.value.innerRuleId = inner.rules.find(r => r.id === inner.ruleId)?.id
    innerLoaded.value = true
  } finally {
    if (sequence === token) loading.value = false
  }
}
async function save(key: Key) {
  if (!values.value || !project.value || saving.value) return
  const inner = key === 'innerRuleId'
  if (inner && !innerLoaded.value) return message.warning('请重新加载内场设置')
  const value = inner && !innerEnabled.value ? 0 : values.value[key]
  if (inner && innerEnabled.value && !value) return message.warning('请选择内场计费规则')
  if (value == null) return message.warning('请填写设置值')
  saving.value = key
  try {
    await saveSetting(project.value.id, key, value, inner ? collectHere.value : undefined)
    message.success('已保存' + rows.find(r => r.key === key)?.label)
  } finally {
    saving.value = undefined
  }
}
defineExpose({ open })
</script>
<style scoped>
nav { display: flex; gap: 4px; padding: 4px; margin-bottom: 14px; background: var(--el-fill-color-light); border-radius: 6px; }
nav button { flex: 1; border: 0; background: transparent; padding: 8px 2px; color: var(--el-text-color-regular); font: inherit; cursor: pointer; border-radius: 4px; }
nav button:hover, nav button[aria-pressed=true] { color: var(--el-color-primary); }
nav button[aria-pressed=true] { background: var(--el-bg-color); font-weight: 600; box-shadow: var(--el-box-shadow-lighter); }
@media (max-width: 480px) {
  nav { display: grid; grid-template-columns: repeat(3, 1fr); }
}
.inner-fee { display: grid; gap: 6px; width: 100%; white-space: normal; }
.hint { font-size: 12px; line-height: 18px; color: var(--el-text-color-secondary); }
.control { display: flex; align-items: center; gap: 8px; white-space: nowrap; }
.control :deep(.el-input-number) { flex: 1; width: 100%; }
</style>

<template>
  <Dialog v-model="visible" title="设置" scroll max-height="68vh" :show-close="!saving" :close-on-press-escape="!saving" :width="isExit ? '1040px' : '820px'">
    <div class="scope">
      <strong>{{ lane?.name }}</strong>
      <el-tag>{{ lane?.direction === 'ENTRY' ? '入口' : '出口' }}</el-tag>
      <span>{{ carpark }}</span>
    </div>
    <section class="range">
      <div class="range-line">
        <strong>应用范围</strong>
        <el-radio-group v-model="scope" :disabled="saving || loading">
          <el-radio-button value="one">当前车道</el-radio-button>
          <el-radio-button value="some">指定车道</el-radio-button>
          <el-radio-button value="all">本车场全部{{ isExit ? '出口' : '入口' }}</el-radio-button>
        </el-radio-group>
        <span v-if="multiple">已选 {{ targets.length }} 条车道</span>
      </div>
      <el-select v-if="scope === 'some'" v-model="chosen" multiple filterable clearable collapse-tags
        collapse-tags-tooltip :max-collapse-tags="4" :disabled="saving" placeholder="按名称或编号选择同方向车道">
        <el-option v-for="item in choices" :key="item.id" :value="item.id" :label="targetLabel(item)" />
      </el-select>
      <p v-if="multiple">以「{{ lane?.name }}」当前表单为模板，仅同步本页勾选的设置。保存后各车道仍可单独修改。</p>
    </section>
    <el-tabs v-model="tab">
      <el-tab-pane label="开闸设置" name="gate" />
      <el-tab-pane label="车道设置" name="lane" />
    </el-tabs>
    <div v-if="multiple" class="range-line sync">
      <strong>同步内容</strong>
      <template v-if="tab === 'gate'">
        <el-checkbox v-model="copyMode" :disabled="saving || !isExit">开闸方式</el-checkbox>
        <el-checkbox v-if="isExit" v-model="copyMissing" :disabled="saving">无入场记录处理</el-checkbox>
      </template>
      <template v-else>
        <el-checkbox v-model="copySeconds" :disabled="saving || isExit">{{ isExit ? '弹窗时间' : '确认入场倒计时' }}</el-checkbox>
        <el-checkbox v-if="!isExit" v-model="copyRecord" :disabled="saving">超时入场处理</el-checkbox>
      </template>
    </div>
    <div v-if="tab === 'lane'" v-loading="loading">
      <template v-if="!isExit">
        <el-form label-position="top" :disabled="saving || loading" class="entry-settings">
          <el-form-item label="确认入场倒计时">
            <el-switch v-model="custom" :disabled="multiple && !copySeconds" active-text="自定义时长" />
            <div v-if="custom" class="duration">
              <el-input-number v-model="seconds" :disabled="multiple && !copySeconds" :min="1" :max="25" :precision="0" controls-position="right" /> 秒
            </div>
            <p>关闭自定义时长时使用 25 秒安全时限。控制卡的等待提示显示 {{ custom ? seconds : 25 }} 秒，语音播报一次。</p>
          </el-form-item>
          <el-form-item label="倒计时结束后">
            <el-radio-group v-model="recordEntry" :disabled="multiple && !copyRecord">
              <el-radio :value="false">不写入入场记录</el-radio>
              <el-radio :value="true">写入入场记录并开始计时</el-radio>
            </el-radio-group>
            <p>两种方式都不会开闸，均保留识别日志。设置对下一次识别生效。</p>
          </el-form-item>
          <el-alert v-if="recordEntry && (!multiple || copyRecord)" title="超时后即使车辆未实际通过，也会生成在场记录并开始计时。请核实现场情况。" type="warning" show-icon :closable="false" />
        </el-form>
      </template>
      <template v-else>
      <label>车道弹窗时间
        <el-input-number v-model="seconds" :disabled="saving" :min="0" :max="3600" :precision="0" /> 秒
      </label>
      <p>0 秒保持原有行为。设置 1 至 3600 秒后，工作台弹窗超时自动关闭，通行记录标记超时。</p>
      <p>手动放行最晚在识别后 25 秒关闭。超时不会开闸或取消收费，待收费订单可从队列重新打开。</p>
      </template>
    </div>
    <div v-show="tab === 'gate'">
    <p v-if="multiple" class="hint">请勾选要同步的车辆类型。可直接沿用表中的值，勾选表头可全选。</p>
    <div class="batch">
      <span>已选 {{ selected.length }} 项</span>
      <el-select v-if="isExit" v-model="batchField" style="width: 145px">
        <el-option label="开闸方式" value="mode" />
        <el-option label="无入场记录" value="missing" />
      </el-select>
      <NoEntryOptions v-if="batchField === 'missing'" :rule="batchRule" :disabled="saving" />
      <el-select v-else v-model="batchMode" placeholder="选择开闸方式" style="width: 160px">
        <el-option v-for="opt in modes" :key="opt.value" v-bind="opt" />
      </el-select>
      <el-button :disabled="saving || !selected.length || (batchField === 'mode' && !batchMode)" @click="applyBatch">批量设置</el-button>
      <span v-if="changed.length" class="dirty">{{ changed.length }} 项未保存</span>
    </div>
    <el-table v-loading="loading" :data="rows" row-key="typeId" max-height="390"
      empty-text="请先在车辆管理中新增车辆类型" @selection-change="selected = $event">
      <el-table-column type="selection" width="45" />
      <el-table-column prop="name" label="车辆类型" min-width="165" />
      <!-- <el-table-column prop="typeCode" label="分类代码" width="105" /> -->
      <el-table-column label="开闸方式" min-width="155">
        <template #default="{ row }">
          <el-select v-model="row.mode" :disabled="saving || (multiple && !copyMode)" :aria-label="row.name + '开闸方式'">
            <el-option v-for="opt in modes" :key="opt.value" v-bind="opt" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column v-if="isExit" label="无入场记录" min-width="330">
        <template #default="{ row }">
          <NoEntryOptions :rule="row" :disabled="saving || (multiple && !copyMissing)" />
        </template>
      </el-table-column>
      <el-table-column v-if="!multiple" label="操作" width="90" align="center">
        <template #default="{ row }">
          <el-button link type="primary" :disabled="saving || original[row.typeId] === signature(row)"
            @click="save([row])">保存</el-button>
        </template>
      </el-table-column>
    </el-table>
    <p v-if="isExit">最近记录范围按同车场、同车牌上次确认出场的时间开始计费。范围内没有出场记录时禁止通行。</p>
    <p v-if="isExit">最低收费按输入金额收取。车道禁止通行优先，手动放行仍需在收费工作台确认。</p>
    <p v-else>自动放行仍需满足收费、余位等通行条件。手动放行需在收费工作台实时通行日志中确认。</p>
    <p>在线主相机通过通信验证后，按当前车道的开闸设置执行。换道后无需单独授权。</p>
    </div>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">关闭</el-button>
      <el-button v-if="multiple" type="primary" :loading="saving" :disabled="!canApply" @click="applyToLanes">
        应用到 {{ targets.length }} 条车道
      </el-button>
      <el-button v-else-if="tab === 'lane'" type="primary" :loading="saving"
        :disabled="loading || !settingsChanged || !Number.isInteger(effectiveSeconds)" @click="saveLane">保存</el-button>
      <el-button v-else type="primary" :loading="saving" :disabled="!changed.length" @click="save(changed)">保存全部</el-button>
    </template>
  </Dialog>
</template>
<script setup lang="ts">
import NoEntryOptions from './NoEntryOptions.vue'
import type { CatalogItem } from '@/api/parking/catalog'
import { applyLaneSettings, laneTargets, type LaneTarget, getPopup, savePopup, getGateRules, saveGateRules, type GateMode, type GateRule } from '@/api/parking/laneGate'

const message = useMessage()
const modes = [
  { value: 'DENY', label: '禁止通行' },
  { value: 'AUTO', label: '自动放行' },
  { value: 'MANUAL', label: '手动放行' }
]
const visible = ref(false)
const loading = ref(false)
const saving = ref(false)
const lane = ref<CatalogItem>()
const scope = ref<'one' | 'some' | 'all'>('one')
const multiple = computed(() => scope.value !== 'one')
const choices = ref<LaneTarget[]>([])
const chosen = ref<number[]>([])
const targets = computed(() => scope.value === 'all' ? choices.value : choices.value.filter(t => chosen.value.includes(t.id)))
const targetLabel = (item: LaneTarget) => item.name + ' · ' + item.code + (item.enabled ? '' : '（停用）')
const copyMode = ref(true)
const copyMissing = ref(false)
const copySeconds = ref(true)
const copyRecord = ref(false)
const carpark = ref('')
const batchMode = ref<GateMode>()
const batchField = ref('mode')
const batchRule = reactive<GateRule>({ typeId: 0, name: '批量', category: '', typeCode: 0, mode: 'AUTO', noEntryMode: 'DENY' })
const rows = ref<GateRule[]>([])
const selected = ref<GateRule[]>([])
const isExit = computed(() => lane.value?.direction === 'EXIT')
const original = ref<Record<number, string>>({})
function fields(row: GateRule) {
  return {
    typeId: row.typeId, mode: row.mode, noEntryMode: row.noEntryMode ?? 'DENY',
    recentMinutes: row.noEntryMode === 'RECENT' ? row.recentMinutes : null,
    minimumCents: row.noEntryMode === 'MINIMUM' ? row.minimumCents : null
  }
}
const signature = (row: GateRule) => JSON.stringify(fields(row))
const changed = computed(() => rows.value.filter(row => signature(row) !== original.value[row.typeId]))
let revision = 0
const tab = ref('gate')
const seconds = ref(0)
const savedSeconds = ref(0)
const custom = ref(false)
const recordEntry = ref(false)
const savedRecord = ref(false)
const effectiveSeconds = computed(() => isExit.value || custom.value ? seconds.value : 0)
const settingsChanged = computed(() => effectiveSeconds.value !== savedSeconds.value || recordEntry.value !== savedRecord.value)
async function saveLane() {
  if (!lane.value || saving.value || !Number.isInteger(effectiveSeconds.value)) return
  saving.value = true
  try {
    await savePopup(lane.value.id, effectiveSeconds.value, recordEntry.value)
    savedSeconds.value = effectiveSeconds.value
    savedRecord.value = recordEntry.value
    message.success('车道设置已保存')
  } finally {
    saving.value = false
  }
}

async function open(item: CatalogItem, name: string) {
  if (saving.value) return
  const current = ++revision
  tab.value = 'gate'
  scope.value = 'one'
  choices.value = []
  chosen.value = [item.id]
  copyMode.value = copySeconds.value = true
  copyMissing.value = copyRecord.value = false
  lane.value = item
  carpark.value = name
  rows.value = []
  selected.value = []
  batchMode.value = undefined
  batchField.value = 'mode'
  Object.assign(batchRule, { noEntryMode: 'DENY', minimumCents: null, recentMinutes: null })
  loading.value = true
  visible.value = true
  try {
    const [data, timeout, lanes] = await Promise.all([getGateRules(item.id), getPopup(item.id), laneTargets(item.id)])
    if (current !== revision) return
    choices.value = lanes
    custom.value = timeout.seconds > 0
    savedSeconds.value = isExit.value ? timeout.seconds : Math.min(25, timeout.seconds)
    seconds.value = isExit.value ? timeout.seconds : savedSeconds.value || 25
    recordEntry.value = savedRecord.value = !isExit.value && !!timeout.recordEntry
    original.value = Object.fromEntries(data.map(row => [row.typeId, signature(row)]))
    rows.value = data
  } catch {
    if (current === revision) visible.value = false
  } finally {
    if (current === revision) loading.value = false
  }
}
defineExpose({ open })

function applyBatch() {
  if (multiple.value && (batchField.value === 'missing' ? !copyMissing.value : !copyMode.value)) {
    return message.warning('请先勾选对应的同步内容')
  }
  if (batchField.value === 'missing') {
    const { noEntryMode, recentMinutes, minimumCents } = fields(batchRule)
    for (const row of selected.value) Object.assign(row, { noEntryMode, recentMinutes, minimumCents })
    return
  }
  if (!batchMode.value) return
  for (const row of selected.value) row.mode = batchMode.value
}
function invalidPolicy(changes: GateRule[]) {
  for (const row of changes) {
    if (row.noEntryMode === 'MINIMUM' && (!row.minimumCents || row.minimumCents < 1)) {
      return row.name + '请填写大于 0 元的最低收费金额'
    }
    if (row.noEntryMode === 'RECENT' && (!row.recentMinutes || row.recentMinutes < 1)) {
      return row.name + '请填写最近出场记录的分钟数'
    }
  }
}

const canApply = computed(() => !loading.value && targets.value.length > 0 && (tab.value === 'gate'
  ? selected.value.length > 0 && (copyMode.value || copyMissing.value)
  : (copySeconds.value || copyRecord.value) && (!copySeconds.value || Number.isInteger(effectiveSeconds.value))))

async function applyToLanes() {
  const source = lane.value
  if (!source?.direction || !canApply.value || saving.value) return
  const gate = tab.value === 'gate'
  const rowsToCopy = selected.value.slice()
  if (gate && copyMissing.value) {
    const error = invalidPolicy(rowsToCopy)
    if (error) return message.warning(error)
  }
  const ids = targets.value.map(item => item.id)
  const data = {
    laneId: source.id, direction: source.direction, targets: ids,
    ...(gate ? { rules: rowsToCopy.map(fields), copyMode: copyMode.value, copyMissing: copyMissing.value }
      : { seconds: copySeconds.value ? effectiveSeconds.value : undefined,
          recordEntry: copyRecord.value ? recordEntry.value : undefined })
  }
  const content = gate
    ? [copyMode.value && '开闸方式', copyMissing.value && '无入场记录处理'].filter(Boolean).join('、')
      + '（' + rowsToCopy.map(row => copyMode.value ? row.name + '：' + modes.find(m => m.value === row.mode)?.label : row.name).join('、') + '）'
    : [copySeconds.value && (effectiveSeconds.value ? effectiveSeconds.value + ' 秒' : isExit.value ? '关闭弹窗计时' : '默认 25 秒'),
        copyRecord.value && (recordEntry.value ? '超时写入在场记录并开始计时' : '超时不写入在场记录')].filter(Boolean).join('、')
  const names = targets.value.slice(0, 6).map(targetLabel).join('、') + (ids.length > 6 ? '等' : '')
  saving.value = true
  try {
    try {
      await message.confirm('将「' + content + '」应用到' + carpark.value + '的 ' + ids.length + ' 条车道（' + names + '）。是否继续？', '确认批量设置')
    } catch { return }
    const count = await applyLaneSettings(data)
    if (ids.includes(source.id)) {
      if (gate) {
        for (const row of rowsToCopy) {
          const old = JSON.parse(original.value[row.typeId])
          const updated = fields(row)
          if (!copyMode.value) updated.mode = old.mode
          if (!copyMissing.value) Object.assign(updated, { noEntryMode: old.noEntryMode, recentMinutes: old.recentMinutes, minimumCents: old.minimumCents })
          original.value[row.typeId] = JSON.stringify(updated)
        }
      } else {
        if (copySeconds.value) savedSeconds.value = effectiveSeconds.value
        if (copyRecord.value) savedRecord.value = recordEntry.value
      }
    }
    message.success('已更新 ' + count + ' 条车道')
  } finally {
    saving.value = false
  }
}

async function save(changes: GateRule[]) {
  if (!lane.value || saving.value || !changes.length) return
  const error = invalidPolicy(changes)
  if (error) return message.warning(error)
  const rules = changes.map(fields)
  saving.value = true
  try {
    await saveGateRules(lane.value.id, rules)
    for (const rule of rules) original.value[rule.typeId] = JSON.stringify(rule)
    message.success('开闸设置已保存')
  } finally {
    saving.value = false
  }
}
</script>
<style scoped>
.range { padding: 12px 16px; background: var(--el-fill-color-light); border-radius: 8px; margin-bottom: 8px; }
.range-line { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.range-line > span { color: var(--el-color-primary); }
.range .el-select { margin-top: 12px; }
.sync { margin-bottom: 10px; }
.hint { margin: 0 0 10px; }

.entry-settings { padding: 10px 4px; }
.entry-settings p { width: 100%; line-height: 1.6; margin-top: 6px; }
.duration { margin-left: 20px; }
.duration .el-input-number { width: 116px; margin-right: 5px; }
.scope, .batch { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; margin-bottom: 16px; }
.scope strong { font-size: 18px; }
.scope span, p { color: var(--el-text-color-secondary); }
p { margin: 12px 0 0; font-size: 13px; }
.dirty { color: var(--el-color-warning); margin-left: auto; }
</style>

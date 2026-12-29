<script setup lang="ts">
import { computed, ref, watch } from 'vue'

const model = defineModel<string>()
const emit = defineEmits<{ input: [value: string] }>()
const visible = ref(false)
const draft = ref('')
const cursor = ref(0)
const province = ref(true)
const keys = computed(() =>
  province.value
    ? '京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼台'
    : '1234567890ABCDEFGHJKLMNPQRSTUVWXYZ领学港澳航无警使挂试超-'
)
const count = computed(() => Math.min(24, Math.max(8, draft.value.length)))

// 收费工作台可能在编辑期间切换车辆
watch(model, () => {
  visible.value = false
})

function select(index: number) {
  cursor.value = Math.min(index, draft.value.length)
  province.value = cursor.value === 0
}
function open() {
  draft.value = model.value ?? ''
  select(draft.value.length)
  visible.value = true
}
function enter(key: string) {
  const i = cursor.value
  if (i >= 24) return
  draft.value = draft.value.slice(0, i) + key + draft.value.slice(i + 1)
  select(i + 1)
}
function clearDraft() {
  draft.value = ''
  select(0)
}
function backspace() {
  const i = Math.max(0, cursor.value - 1)
  draft.value = draft.value.slice(0, i) + draft.value.slice(i + 1)
  select(i)
}
function confirm() {
  const value = draft.value.replace(/[oO]/g, '0').replace(/[iI]/g, '1')
  if (value !== (model.value ?? '')) {
    model.value = value
    emit('input', value)
  }
  visible.value = false
}
</script>

<template>
  <button
    type="button"
    class="plate-trigger"
    aria-label="打开车牌键盘"
    title="车牌键盘"
    aria-haspopup="dialog"
    @mousedown.prevent
    @click.stop="open"
  >
    <svg
      width="19"
      height="19"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="1.7"
      aria-hidden="true"
    >
      <rect x="1" y="5" width="22" height="14" rx="2.5" />
      <path stroke-dasharray="2 1.5" d="M4 9h16M4 12h16" />
      <path d="M7 15.5h10" />
    </svg>
  </button>

  <el-dialog
    v-if="visible"
    v-model="visible"
    append-to-body
    align-center
    :show-close="false"
    title="车牌键盘"
    width="min(536px, 98vw)"
    style="padding: 12px; max-height: 96dvh; overflow: auto"
  >
    <template #header>
      <div class="plate-actions">
        <button type="button" class="cancel" @click="visible = false">关闭</button>
        <strong>车牌键盘</strong>
        <button type="button" class="confirm" @click="confirm">确定</button>
      </div>
    </template>
    <div class="plate-pad">
      <div class="plate-slots">
        <button
          v-for="n in count"
          :key="n"
          type="button"
          :aria-label="'第' + n + '位'"
          :class="{ active: cursor === n - 1 }"
          @click="select(n - 1)"
          >{{ draft[n - 1] }}</button
        >
      </div>
      <div class="plate-keys" :class="{ provinces: province }">
        <button v-for="key in keys" :key="key" type="button" @click="enter(key)">{{ key }}</button>
      </div>
      <div class="plate-tools">
        <button type="button" @click="province = !province">{{
          province ? '字母数字' : '省份'
        }}</button>
        <button type="button" @click="clearDraft">清空</button>
        <button type="button" class="cancel" @click="backspace">⌫ 退格</button>
      </div>
      <div class="plate-tip">车牌中的 O 按 0 处理，I 按 1 处理</div>
    </div>
  </el-dialog>
</template>

<style scoped>
button.plate-trigger {
  display: inline-grid;
  place-items: center;
  width: 24px;
  height: 24px;
  padding: 0;
  color: var(--el-color-primary);
  background: transparent;
  border: 0;
  cursor: pointer;
  pointer-events: auto;
}
.plate-actions,
.plate-pad {
  --accent: #008c87;
}
.plate-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 16px;
}
.plate-actions button,
.plate-pad button {
  min-width: 0;
  padding: 0;
  font: inherit;
  color: var(--el-text-color-primary);
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 5px;
  cursor: pointer;
  touch-action: manipulation;
}
.plate-actions button {
  padding: 6px 12px;
  border: 0;
}
.plate-actions .confirm {
  background: var(--accent);
  color: white;
}
.plate-actions .cancel,
.plate-tools .cancel {
  color: var(--el-color-danger);
}
.plate-slots,
.plate-keys,
.plate-tools {
  display: grid;
  gap: clamp(3px, 1vw, 6px);
  grid-template-columns: repeat(10, 1fr);
  grid-auto-rows: clamp(38px, 6.5dvh, 50px);
  font-size: clamp(16px, 4vw, 20px);
}
.plate-slots,
.provinces {
  grid-template-columns: repeat(8, 1fr);
}
.plate-slots {
  margin-bottom: 14px;
  font-weight: 600;
}
.plate-slots button,
.plate-tools button:first-child {
  color: var(--accent);
  border-color: var(--accent);
}
.plate-slots .active,
.plate-pad button:active {
  background: var(--el-fill-color);
  outline: 2px solid var(--accent);
  outline-offset: -2px;
}
.plate-tools {
  grid-template-columns: repeat(3, 1fr);
  margin-top: 8px;
  font-size: 16px;
}
.plate-tip {
  margin-top: 10px;
  color: var(--el-text-color-secondary);
  text-align: center;
}
</style>

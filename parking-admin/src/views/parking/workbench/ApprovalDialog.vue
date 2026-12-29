<template>
  <el-dialog :model-value="true" append-to-body align-center width="min(480px, 94vw)"
    :title="action" :show-close="false" :close-on-click-modal="false" :close-on-press-escape="false">
    <template #header>
      <div class="approval-top">
        <strong>{{ action }}</strong>
        <span :class="{ urgent: seconds <= 5 }"><Icon icon="ep:timer" /> {{ seconds }} 秒后关闭</span>
      </div>
    </template>
    <section class="approval-body">
      <div class="location"><Icon icon="ep:location" /> {{ current.name }}</div>
      <strong class="plate">{{ current.plateNo }}</strong>
      <p>{{ current.direction === 'ENTRY' ? '确认后开闸，同车牌在场记录以本次入场为准。' : '待收金额 0.00 元，确认后开闸放行。' }}</p>
      <p v-if="current.direction === 'ENTRY'" :class="{ warning: current.recordTimeoutEntry }">
        {{ current.recordTimeoutEntry ? '超时将写入在场记录并开始计时，不开闸。取消仅收起弹窗。' : '超时不写入场记录，不开闸。' }}
      </p>
      <div class="actions" :key="current.passageId">
        <el-button type="danger" plain :disabled="busy" @click="emit('dismiss', current)">
          <Icon icon="ep:close" />取消
        </el-button>
        <el-button type="success" :loading="busy" @click="emit('confirm', current)">
          <Icon v-if="!busy" icon="ep:check" />{{ action }}
        </el-button>
      </div>
      <div v-if="queue.length > 1" class="queue">
        <div class="queue-title"><strong>等待确认 · {{ queue.length - 1 }} 辆</strong>点击车牌切换</div>
        <div class="choices">
          <button v-for="lane in queue" :key="lane.passageId" type="button" :disabled="busy"
            :aria-pressed="lane.passageId === current.passageId" @click="emit('choose', lane.passageId!)">
            <strong>{{ lane.plateNo }}</strong>
            <span>{{ lane.direction === 'ENTRY' ? '入场' : '出场' }} · {{ lane.name }}</span>
          </button>
        </div>
      </div>
    </section>
  </el-dialog>
</template>

<script setup lang="ts">
import type { WorkbenchLane } from '@/api/parking/operations'

const props = defineProps<{ current: WorkbenchLane; queue: WorkbenchLane[]; seconds: number; busy: boolean }>()
const emit = defineEmits<{ choose: [id: number]; dismiss: [lane: WorkbenchLane]; confirm: [lane: WorkbenchLane] }>()
const action = computed(() => props.current.direction === 'ENTRY' ? '确认入场' : '确认出场')
</script>

<style scoped>
.approval-top, .queue-title { display: flex; justify-content: space-between; align-items: center; }
.approval-top { padding: 4px 4px 0; color: var(--el-text-color-primary); font-size: 18px; }
.approval-top span, .location { display: flex; align-items: center; gap: 5px; font-size: 14px; }
.approval-top span { font-variant-numeric: tabular-nums; color: var(--el-text-color-regular); }
.approval-top .urgent { color: var(--el-color-danger); }
.approval-body { padding: 4px; text-align: center; }
.location { justify-content: center; overflow-wrap: anywhere; }
.plate { display: block; margin: 8px 0; font-size: clamp(28px, 7vw, 38px); line-height: 1.3; letter-spacing: 2px; color: var(--el-text-color-primary); overflow-wrap: anywhere; }
p { margin: 0 0 22px; font-size: 13px; line-height: 1.6; }
.warning { color: var(--el-color-warning-dark-2); font-weight: 600; }
p + p { margin-top: -14px; }
.actions, .choices { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.actions .el-button { margin: 0; height: 48px; border-radius: 8px; font-size: 17px; font-weight: 600; }
.actions :deep(.iconify) { margin-right: 6px; }
.actions .el-button--success { --el-button-bg-color: #11804f; --el-button-border-color: #11804f; --el-button-hover-bg-color: #09683e; --el-button-hover-border-color: #09683e; }
.actions .el-button--danger { --el-button-text-color: #c13135; --el-button-bg-color: #fff2f2; --el-button-border-color: #f7b7b9; }
.queue { margin-top: 20px; border-top: 1px solid var(--el-border-color-lighter); padding-top: 14px; }
.queue-title { font-size: 13px; margin-bottom: 10px; }
.queue-title strong { font-size: 14px; color: var(--el-text-color-primary); }
.choices { max-height: 24vh; overflow: auto; gap: 8px; }
.choices button { text-align: left; padding: 9px 12px; border-radius: 7px; border: 1px solid var(--el-border-color); background: var(--el-bg-color); color: var(--el-text-color-primary); cursor: pointer; overflow-wrap: anywhere; }
.choices button[aria-pressed=true] { background: var(--el-color-primary-light-9); border-color: var(--el-color-primary); color: var(--el-color-primary); }
.choices button:hover { border-color: var(--el-color-primary); }
.choices strong { font-size: 16px; }
.choices span { display: block; margin-top: 4px; font-size: 12px; }
</style>

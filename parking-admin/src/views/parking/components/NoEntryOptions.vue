<template>
  <div class="missing-options">
    <el-select v-model="rule.noEntryMode" :disabled="disabled" :aria-label="rule.name + '无入场记录'"
      style="width: 155px" @change="resetValues">
      <el-option label="跟随车场设置" value="INHERIT" />
      <el-option label="自动放行" value="AUTO" />
      <el-option label="最低收费" value="MINIMUM" />
      <el-option label="禁止通行" value="DENY" />
      <el-option label="最近记录范围" value="RECENT" />
    </el-select>
    <template v-if="rule.noEntryMode === 'RECENT'">
      <el-input-number v-model="rule.recentMinutes" :min="1" :max="5256000" :precision="0" :controls="false"
        :disabled="disabled" placeholder="时长" aria-label="最近出场时长" style="width: 90px" />
      <span>分钟</span>
    </template>
    <template v-if="rule.noEntryMode === 'MINIMUM'">
      <el-input-number :model-value="rule.minimumCents == null ? undefined : rule.minimumCents / 100"
        :min="0" :max="1000000" :precision="2" :step="0.01" :controls="false" :disabled="disabled"
        placeholder="输入金额" aria-label="最低收费金额" style="width: 100px"
        @update:model-value="value => rule.minimumCents = value == null ? null : Math.round(value * 100)" />
      <span>元</span>
    </template>
  </div>
</template>
<script setup lang="ts">
import type { GateRule } from '@/api/parking/laneGate'
const props = defineProps<{ rule: GateRule; disabled: boolean }>()
function resetValues() {
  props.rule.recentMinutes = props.rule.noEntryMode === 'RECENT' ? 600 : null
  props.rule.minimumCents = null
}
</script>
<style scoped>
.missing-options { display: flex; align-items: center; gap: 7px; white-space: nowrap; }
</style>

<template>
  <div class="charge-list" aria-label="待收费车道">
    <button v-for="item in lanes" :key="item.passageId" type="button"
      :aria-pressed="item.passageId === current" @click="$emit('choose', item)">
      <span>{{ item.name }}</span>
      <strong>{{ item.plateNo || '无车牌' }}</strong>
      <b>{{ deskMoney(item.dueCents, digits) }}</b>
    </button>
  </div>
</template>
<script setup lang="ts">
import type { WorkbenchLane } from '@/api/parking/operations'
import { deskMoney } from '@/api/parking/settings'
defineProps<{ digits?: number; lanes: WorkbenchLane[]; current?: number }>()
defineEmits<{ choose: [lane: WorkbenchLane] }>()
</script>
<style scoped>
.charge-list {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(195px, 100%), 1fr));
  gap: 8px;
  max-height: min(180px, 24vh);
  overflow: auto;
  margin-bottom: 12px;
}
button {
  display: grid;
  grid-template-columns: 1fr auto;
  align-items: center;
  gap: 4px 8px;
  border: 1px solid var(--el-border-color);
  background: var(--el-bg-color);
  border-radius: 6px;
  text-align: left;
  padding: 8px 10px;
  color: var(--el-text-color-primary);
  cursor: pointer;
}
button:hover, button[aria-pressed="true"] {
  background: var(--el-color-primary-light-9);
  border-color: var(--el-color-primary);
}
span { grid-column: 1 / -1; font-size: 13px; color: var(--el-text-color-regular); }
strong { font-size: 15px; overflow-wrap: anywhere; }
b { color: var(--el-color-danger); font-variant-numeric: tabular-nums; }
</style>

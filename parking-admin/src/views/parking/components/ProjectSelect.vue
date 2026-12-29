<template>
  <el-select v-model="project" clearable filterable :disabled="disabled"
    :placeholder="placeholder" :loading="loading">
    <el-option v-for="item in projects" :key="item.id" :label="item.name" :value="item.id" />
  </el-select>
</template>

<script setup lang="ts">
import type { CatalogItem } from '@/api/parking/catalog'

defineProps<{ projects: CatalogItem[]; placeholder: string; disabled?: boolean; loading?: boolean }>()
const project = defineModel<number>()
</script>

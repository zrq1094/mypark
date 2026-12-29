<template>
  <el-form-item :label="label">
    <el-cascader v-model="regionPath" v-loading="loading" :options="regions"
      :props="{ value: 'id', label: 'name' }" placeholder="请选择省 / 市 / 区县"
      filterable clearable class="w-full" @change="updateAddress" />
  </el-form-item>
  <el-form-item label="详细地址">
    <el-input v-model="detailAddress" :maxlength="255 - regionPrefix.length"
      :placeholder="placeholder" clearable @input="updateAddress" />
  </el-form-item>
</template>

<script setup lang="ts">
import { getAreaTree } from '@/api/system/area'

defineProps<{ label: string; placeholder: string }>()
const address = defineModel<string>()
interface Region { id: number; name: string; children?: Region[] }
const regions = shallowRef<Region[]>([])
const regionPath = ref<number[]>([])
const detailAddress = ref(address.value ?? '')
const loading = ref(false)

function updateAddress() {
  address.value = regionPrefix.value + detailAddress.value.trim()
}

// Municipalities can have identical province and city names.
const regionPrefix = computed(() => {
  let options = regions.value
  let prefix = ''
  for (const id of regionPath.value ?? []) {
    const region = options.find(item => item.id === id)
    if (!region) break
    if (!prefix.endsWith(region.name)) prefix += region.name
    options = region.children ?? []
  }
  return prefix
})

function splitAddress() {
  detailAddress.value = address.value ?? ''
  regionPath.value = []
  let options = regions.value
  let remaining = detailAddress.value
  const path: number[] = []
  let previous = ''
  while (options.length) {
    const region = options.find(node => remaining.startsWith(node.name))
      ?? options.find(node => node.name === previous)
    if (!region) return
    path.push(region.id)
    if (remaining.startsWith(region.name)) remaining = remaining.slice(region.name.length)
    previous = region.name
    options = region.children ?? []
  }
  regionPath.value = path
  detailAddress.value = remaining
}

onMounted(async () => {
  loading.value = true
  try {
    regions.value = await getAreaTree()
    splitAddress()
  } catch {
    // Keep legacy addresses editable if the area service is unavailable.
  } finally {
    loading.value = false
  }
})
</script>

<script setup lang="ts">
import PlateKeyboard from './PlateKeyboard.vue'

defineOptions({ inheritAttrs: false })
defineProps<{ disabled?: boolean; readonly?: boolean }>()
const model = defineModel<string>()
const emit = defineEmits<{ input: [value: string] }>()
</script>

<template>
  <el-input
    v-bind="$attrs"
    v-model="model"
    :disabled="disabled"
    :readonly="readonly"
    @input="emit('input', $event)"
  >
    <template #suffix>
      <PlateKeyboard v-if="!disabled && !readonly" v-model="model" @input="emit('input', $event)" />
    </template>
  </el-input>
</template>

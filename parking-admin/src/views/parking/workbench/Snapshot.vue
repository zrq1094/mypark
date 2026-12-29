<template>
  <img v-if="src" :src="src" :alt="plateOnly ? '车牌特写' : '最近一次识别抓拍'" />
  <span v-else class="missing"
    ><Icon v-if="!plateOnly" icon="ep:camera" :size="28" />{{ hint }}</span
  >
</template>
<script setup lang="ts">
import request from '@/config/axios'
import { ossPicture } from '@/api/parking/oss'
import type { WorkbenchLane } from '@/api/parking/operations'
const props = defineProps<{ projectId: number; lane: WorkbenchLane; plateOnly?: boolean }>()
const src = ref('')
const hint = ref('')
// Polling replaces lane objects. Download again only when the image or its binding changes.
watch(
  [
    () => props.projectId,
    () => props.lane.imageId,
    () => props.lane.plateImageId,
    () => props.lane.ossFullId,
    () => props.lane.ossPlateId,
    () => props.lane.ossServiceId,
    () => props.lane.ossUpdatedAt
  ],
  async (_, __, cleanup) => {
    let cancelled = false
    cleanup(() => {
      cancelled = true
      if (src.value) URL.revokeObjectURL(src.value)
      src.value = ''
    })
    const { projectId, lane } = props
    const plate =
      props.plateOnly ||
      (!lane.imageId &&
        !(lane.ossFullId && lane.ossServiceId) &&
        Boolean(lane.plateImageId || lane.ossPlateId))
    const id = plate ? lane.plateImageId : lane.imageId
    const passage = plate ? lane.ossPlateId : lane.ossFullId
    if (!id && (!passage || !lane.ossServiceId)) {
      hint.value = passage ? '未绑定可用的 OSS 服务' : '暂无抓拍'
      return
    }
    hint.value = '读取抓拍中'
    try {
      const blob = id
        ? await request.download<Blob>({ url: '/parking/image/get', params: { projectId, id } })
        : await ossPicture(projectId, passage!, plate)
      if (cancelled) return
      if (blob.type.startsWith('image/')) src.value = URL.createObjectURL(blob)
      else hint.value = '抓拍不可用'
    } catch {
      if (!cancelled) hint.value = '读取失败，请刷新重试'
    }
  },
  { immediate: true }
)
</script>
<style scoped>
img {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: contain;
}
.missing {
  display: grid;
  justify-items: center;
  gap: 5px;
  color: #a2b8c4;
  font-size: 12px;
}
</style>

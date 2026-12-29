<template>
  <el-dialog v-model="visible" title="车道二维码" width="420px" append-to-body align-center>
    <div class="lane-qr">
      <strong>{{ project }} · {{ lane?.name }}</strong>
      <div>{{ purpose }}{{ lane?.enabled ? '' : '（车道已停用）' }}</div>
      <img v-if="png" :src="png" :alt="purpose" width="240" height="240" />
      <el-input v-if="url" :model-value="url" readonly @focus="selectLink" />
      <el-alert v-if="warning" :title="warning" type="warning" :closable="false" show-icon />
    </div>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
      <el-button type="primary" :disabled="!png" @click="download">下载二维码</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import request from '@/config/axios'
import QRCode from 'qrcode'
import type { CatalogItem } from '@/api/parking/catalog'

const visible = ref(false)
const lane = ref<CatalogItem>()
const project = ref('')
const png = ref('')
const url = ref('')
const warning = ref('')
const purpose = computed(() => lane.value?.direction === 'ENTRY' ? '入口 · 无牌车请扫屏幕动态码' : '出口 · 扫码缴费')

async function open(row: CatalogItem, projectName?: string) {
  lane.value = row
  project.value = projectName || '车场 ' + row.projectId
  png.value = url.value = warning.value = ''
  visible.value = true
  try {
    const base = await request.get<string>({ url: '/parking/lane/qr-base', params: { projectId: row.projectId, laneId: row.id } })
    if (lane.value?.id !== row.id) return
    const link = new URL(base || import.meta.env.VITE_LANE_QR_URL || '/h5/lane.html', location.origin)
    if (!['http:', 'https:'].includes(link.protocol) || link.username || link.password) throw new Error()
    link.searchParams.set('laneId', String(row.id))
    url.value = link.href
    if (['localhost', '127.0.0.1', '[::1]'].includes(link.hostname)) {
      warning.value = '当前为本机预览码，手机无法访问。正式张贴前请配置车主端地址。'
    }
    const data = await QRCode.toDataURL(link.href, { width: 1024, margin: 4, errorCorrectionLevel: 'M' })
    if (lane.value?.id === row.id) png.value = data
  } catch {
    if (lane.value?.id === row.id) warning.value = '二维码生成失败，请检查车主端地址。'
  }
}

function selectLink(event: FocusEvent) {
  if (event.target instanceof HTMLInputElement) event.target.select()
}

function download() {
  const link = document.createElement('a')
  link.href = png.value
  link.download = [project.value, lane.value?.name, lane.value?.id, purpose.value].join('-').replace(/[\\/:*?"<>|]/g, '_') + '.png'
  link.click()
}

defineExpose({ open })
</script>

<style scoped>
.lane-qr {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  overflow-wrap: anywhere;
}
.lane-qr strong { font-size: 17px; color: var(--el-text-color-primary); }
</style>

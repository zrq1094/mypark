<template>
  <el-button :disabled="!projectId" type="primary" plain @click="open">
    <Icon icon="ep:upload" class="mr-5px" />批量导入
  </el-button>
  <Dialog v-model="visible" title="批量导入月租车辆" width="min(650px, 95vw)" :fullscreen="false"
    :show-close="!busy" :close-on-press-escape="!busy" scroll max-height="65vh">
    <div class="import-info">
      <strong>{{ projectName }}</strong>
      <el-button link type="primary" :loading="downloading" @click="template">
        <Icon icon="ep:download" class="mr-5px" />下载 Excel 模板
      </el-button>
    </div>
    <p>每行一条月租，多个车牌用逗号分隔，共享该行车位数。车辆类型从模板下拉列表选择。</p>
    <p>只新增，不覆盖已有月租。每条月租必须选择收费套餐，固定套餐自动计算结束时间和应付金额。自定义须填写结束时间和整笔应付金额。</p>
    <el-upload drag accept=".xlsx" :auto-upload="false" :show-file-list="false"
      :disabled="busy" :on-change="selectFile">
      <Icon icon="ep:upload-filled" :size="32" color="var(--el-color-primary)" />
      <div>{{ file?.name || '拖放 Excel 文件到这里，或点击选择文件' }}</div>
      <small>{{ file ? '点击重新选择文件' : '仅支持 .xlsx，最多 500 条，文件不超过 2 MB' }}</small>
    </el-upload>
    <p v-if="checking">正在校验车牌、有效期和车辆类型…</p>
    <template v-else-if="result">
      <el-alert v-if="result.errors.length" type="error" :closable="false" show-icon
        :title="'有 ' + result.errors.length + ' 行需要修改，整批未导入。请修改后重新上传。'" />
      <el-alert v-else type="success" :closable="false" show-icon
        :title="'校验通过，待新增 ' + result.total + ' 条月租，共 ' + result.plateCount + ' 个车牌。'" />
      <el-table v-if="result.errors.length" :data="result.errors" max-height="200" size="small">
        <el-table-column prop="row" label="Excel 行号" width="100" />
        <el-table-column prop="message" label="错误原因" />
      </el-table>
    </template>
    <template #footer>
      <el-button :disabled="busy" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!ready" @click="submit">确认导入</el-button>
    </template>
  </Dialog>
</template>

<script setup lang="ts">
import type { UploadFile } from 'element-plus'
import request from '@/config/axios'
import download from '@/utils/download'

interface ImportResult {
  total: number
  plateCount: number
  imported: number
  errors: { row: number; message: string }[]
}

const props = defineProps<{ projectId?: number; projectName?: string }>()
const emit = defineEmits(['saved'])
const message = useMessage()
const base = '/parking/vehicle/monthly/import'
const file = shallowRef<File>()
const result = ref<ImportResult>()
const visible = ref(false)
const downloading = ref(false)
const checking = ref(false)
const saving = ref(false)
const busy = computed(() => checking.value || saving.value)
const ready = computed(() => !busy.value && !!result.value?.total && !result.value.errors.length)

function open() {
  file.value = undefined
  result.value = undefined
  visible.value = true
}

async function template() {
  downloading.value = true
  try {
    const blob = await request.download<Blob>({ url: base + '-template', params: { projectId: props.projectId } })
    download.excel(blob, '月租车辆导入模板.xlsx')
  } finally {
    downloading.value = false
  }
}

async function upload(selected: File, preview: boolean) {
  const data = new FormData()
  data.append('file', selected)
  return request.post<ImportResult>({
    url: base, data, headersType: 'multipart/form-data', timeout: 60000,
    params: { projectId: props.projectId, preview }
  })
}

async function selectFile(item: UploadFile) {
  if (busy.value) return
  result.value = undefined
  file.value = undefined
  const selected = item.raw
  if (!selected || !/\.xlsx$/i.test(selected.name) || !selected.size || selected.size > 2 * 1024 * 1024) {
    return message.warning('请选择不超过 2 MB 的非空 .xlsx 文件')
  }
  file.value = selected
  checking.value = true
  try {
    result.value = await upload(selected, true)
  } finally {
    checking.value = false
  }
}

async function submit() {
  if (!ready.value || !file.value) return
  saving.value = true
  try {
    result.value = await upload(file.value, false)
    if (result.value.errors.length) return
    message.success('成功导入 ' + result.value.imported + ' 条月租')
    visible.value = false
    emit('saved')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.import-info { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
p, small { color: var(--el-text-color-secondary); line-height: 1.6; }
p { margin: 8px 0; }
.el-alert { margin-top: 14px; }
:deep(.el-upload-dragger) { padding: 22px 12px; line-height: 1.8; overflow-wrap: anywhere; }
</style>

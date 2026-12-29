<template>
  <ContentWrap>
    <header class="oss-head">
      <div
        ><h2>OSS 服务配置</h2>
        <p>管理阿里云 OSS 抓拍图片。保存后，请在车道管理中选择对应服务。</p>
      </div>
      <el-button type="primary" @click="open()"
        ><Icon icon="ep:plus" class="mr-5px" />新增 OSS 服务</el-button
      >
    </header>
    <el-table v-loading="loading" :data="rows" empty-text="尚未配置 OSS 服务" stripe>
      <el-table-column prop="name" label="服务名称" min-width="150" show-overflow-tooltip />
      <el-table-column prop="bucket" label="Bucket 名称" min-width="160" show-overflow-tooltip />
      <el-table-column prop="region" label="地域 ID" min-width="130" />
      <el-table-column label="附加目录" min-width="120" show-overflow-tooltip>
        <template #default="{ row }">{{ row.prefix || '根目录' }}</template>
      </el-table-column>
      <el-table-column label="绑定车道" prop="lanes" width="96" align="center" />
      <el-table-column label="状态" width="90"
        ><template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'">{{
            row.enabled ? '启用' : '停用'
          }}</el-tag>
        </template></el-table-column
      >
      <el-table-column label="操作" width="140" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="open(row)">编辑</el-button>
          <el-button link type="danger" :disabled="row.lanes > 0" @click="remove(row)"
            >删除</el-button
          >
        </template>
      </el-table-column>
    </el-table>
  </ContentWrap>
  <Dialog
    v-model="visible"
    :title="form.id ? '编辑 OSS 服务' : '新增 OSS 服务'"
    width="590px"
    @closed="form = blank()"
  >
    <el-form label-width="140px" :model="form" @submit.prevent="save">
      <el-form-item label="服务名称" required
        ><el-input v-model.trim="form.name" placeholder="例如：东区车场抓拍" maxlength="80"
      /></el-form-item>
      <el-form-item label="Bucket 名称" required
        ><el-input
          v-model.trim="form.bucket"
          placeholder="oss://存储空间名称/目录/ 中的存储空间名称"
          maxlength="63"
      /></el-form-item>
      <el-form-item label="地域 ID" required>
        <el-input
          v-model.trim="form.region"
          placeholder="如 cn-shenzhen，或粘贴完整 OSS 访问地址"
          maxlength="160"
        />
        <template v-if="endpointBucket && endpointBucket !== form.bucket">
          <small class="bucket-warning"
            >地址中的 Bucket 为 {{ endpointBucket }}，请核对存储空间名称。</small
          >
          <el-button type="primary" link @click="form.bucket = endpointBucket"
            >使用 {{ endpointBucket }}</el-button
          >
        </template>
        <small v-if="regionId">地域 {{ regionId }} · https://oss-{{ regionId }}.aliyuncs.com</small>
        <small v-else-if="form.region" class="bucket-warning"
          >请填地域 ID 或阿里云 OSS 地址，不要包含文件路径</small
        >
      </el-form-item>
      <el-form-item label="附加目录"
        ><el-input
          v-model.trim="form.prefix"
          maxlength="254"
          placeholder="相机路径已含 picture/ 时，请留空"
        />
        <small
          >图片位置示例：{{ form.bucket || 'Bucket' }}/{{
            form.prefix.replace(/^\/+|\/+$/g, '')
              ? form.prefix.replace(/^\/+|\/+$/g, '') + '/'
              : ''
          }}picture/设备目录/抓拍.jpg</small
        >
      </el-form-item>
      <el-form-item label="AccessKey ID" :required="needKey"
        ><el-input
          v-model.trim="form.accessKeyId"
          autocomplete="off"
          :placeholder="needKey ? '请输入 AccessKey ID' : '两项留空保留原密钥'"
      /></el-form-item>
      <el-form-item label="AccessKey Secret" :required="needKey"
        ><el-input
          v-model="form.accessKeySecret"
          type="password"
          autocomplete="new-password"
          show-password
          :placeholder="needKey ? '请输入 AccessKey Secret' : '两项留空保留原密钥'"
        />
        <small>仅授予专用 RAM 用户读取抓拍目录的 oss:GetObject 权限。</small>
      </el-form-item>
      <el-form-item label="启用服务"><el-switch v-model="form.enabled" /></el-form-item>
      <el-alert
        v-if="bound"
        type="warning"
        :closable="false"
        :title="'此服务已绑定 ' + bound + ' 条车道。修改配置或停用将影响这些车道的图片查看。'"
      />
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="save">保存</el-button>
    </template>
  </Dialog>
</template>
<script setup lang="ts">
import { ossList, saveOss, deleteOss, type OssRow, type OssForm } from '@/api/parking/oss'
defineOptions({ name: 'ParkingOssConfig' })
const message = useMessage()
const rows = ref<OssRow[]>([])
const loading = ref(false)
const saving = ref(false)
const visible = ref(false)
const bound = ref(0)
const original = ref('')
const blank = (): OssForm => ({
  name: '',
  bucket: '',
  region: '',
  prefix: '',
  enabled: true,
  accessKeyId: '',
  accessKeySecret: ''
})
const form = ref(blank())
const endpoint = computed(() =>
  form.value.region
    .toLowerCase()
    .match(
      /^(?:https?:\/\/)?(?:([a-z0-9][a-z0-9-]{1,61}[a-z0-9])\.)?oss-([a-z0-9-]+)\.aliyuncs\.com\/?$/
    )
)
const endpointBucket = computed(() => endpoint.value?.[1] || '')
const regionId = computed(() => {
  const id = (endpoint.value?.[2] ?? form.value.region.toLowerCase().replace(/^oss-/, '')).replace(
    /-internal$/,
    ''
  )
  return id.length <= 48 && /^[a-z]{2,4}-[a-z0-9]+(?:-[a-z0-9]+)*$/.test(id) ? id : ''
})
const needKey = computed(() => !form.value.id || original.value !== form.value.bucket)
async function load() {
  loading.value = true
  try {
    rows.value = await ossList()
  } finally {
    loading.value = false
  }
}
function open(row?: OssRow) {
  form.value = blank()
  if (row) {
    const { id, name, bucket, region, prefix, enabled } = row
    Object.assign(form.value, { id, name, bucket, region, prefix, enabled })
  }
  original.value = row?.bucket ?? ''
  bound.value = row?.lanes ?? 0
  visible.value = true
}
async function save() {
  const data = form.value
  if (saving.value) return
  if (!data.name) return message.warning('请填写服务名称')
  if (endpointBucket.value && endpointBucket.value !== data.bucket)
    return message.warning('请核对 Bucket 名称，地址中的存储空间为 ' + endpointBucket.value)
  if (!/^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$/.test(data.bucket))
    return message.warning('请输入 3 到 63 位 Bucket 名称，不含域名和目录')
  if (!regionId.value) return message.warning('请填写地域 ID（如 cn-shenzhen）或阿里云 OSS 地址')
  if (
    (needKey.value || data.accessKeyId || data.accessKeySecret) &&
    !(data.accessKeyId && data.accessKeySecret)
  )
    return message.warning('请同时填写 AccessKey ID 和 Secret')
  saving.value = true
  try {
    await saveOss({ ...data, region: regionId.value })
    visible.value = false
    form.value = blank()
    message.success('OSS 配置已保存')
    await load()
  } finally {
    saving.value = false
  }
}
async function remove(row: OssRow) {
  try {
    await message.confirm(
      '确认删除「' + row.name + '」的连接配置？OSS 中的图片会保留。',
      '删除 OSS 服务'
    )
  } catch {
    return
  }
  await deleteOss(row.id)
  await load()
}
onMounted(load)
</script>
<style scoped>
.bucket-warning {
  color: var(--el-color-danger);
}
.oss-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 20px;
}
h2 {
  font-size: 18px;
  margin: 0;
}
p,
small {
  color: var(--el-text-color-secondary);
  line-height: 1.6;
  margin: 6px 0 0;
  overflow-wrap: anywhere;
}
</style>

<template>
  <Dialog v-model="visible" :title="data.id ? '编辑项目' : '新增项目'" width="520px">
    <el-form ref="formRef" v-loading="loading" :model="data" label-width="105px" @submit.prevent>
      <el-form-item label="项目名称" prop="name"
        :rules="[{ required: true, whitespace: true, message: '请输入项目名称' }]">
        <el-input v-model.trim="data.name" maxlength="30" placeholder="请输入项目名称" />
      </el-form-item>
      <el-form-item label="项目联系人" prop="contactName"
        :rules="[{ required: true, whitespace: true, message: '请输入项目联系人' }]">
        <el-input v-model.trim="data.contactName" maxlength="30" placeholder="请输入项目联系人" />
      </el-form-item>
      <el-form-item label="联系人电话" prop="contactMobile">
        <el-input v-model.trim="data.contactMobile" type="tel" maxlength="32" placeholder="请输入联系人电话" />
      </el-form-item>
      <RegionAddress v-if="visible" v-model="data.address" label="项目地址" placeholder="请输入街道、门牌号或楼栋" />
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="loading" @click="submit">保存</el-button>
    </template>
  </Dialog>
</template>

<script setup lang="ts">
import RegionAddress from '@/components/RegionAddress/index.vue'
import { renameProject } from '@/hooks/web/useProjectName'
import * as TenantApi from '@/api/system/tenant'
import type { FormInstance } from 'element-plus'

const visible = ref(false)
const loading = ref(false)
const formRef = ref<FormInstance>()
const empty = () => ({ name: '', contactName: '', contactMobile: '', address: '' })
const data = ref<TenantApi.ProjectForm>(empty())
const emit = defineEmits(['success'])
const message = useMessage()

async function open(type: string, id?: number) {
  data.value = empty()
  if (type === 'update' && id) {
    const row = await TenantApi.getTenant(id)
    data.value = { id, name: row.name, contactName: row.contactName,
      contactMobile: row.contactMobile ?? '', address: row.address ?? '' }
  }
  visible.value = true
  await nextTick()
  formRef.value?.clearValidate()
}
defineExpose({ open })

async function submit() {
  if (loading.value || !await formRef.value?.validate().catch(() => false)) return
  if (data.value.address.length > 255) {
    message.warning('项目地址总长度不能超过 255 个字符')
    return
  }
  loading.value = true
  try {
    if (data.value.id) {
      await TenantApi.updateTenant(data.value)
      renameProject(data.value.id, data.value.name)
    } else await TenantApi.createTenant(data.value)
    visible.value = false
    message.success('保存成功')
    emit('success')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <el-dialog v-model="visible" title="商家管理" width="min(1100px,96vw)" append-to-body>
    <div class="tools">
      <b>{{ lot }}</b>
      <el-input
        v-model.trim="keyword"
        clearable
        placeholder="搜索商家名称、联系人或账号"
        style="width: 260px"
      />
      <el-button type="primary" @click="edit()">新增商家</el-button>
    </div>
    <el-table :data="filtered" stripe>
      <el-table-column prop="name" label="商家名称" min-width="150" />
      <el-table-column label="商家类型" width="108"
        ><template #default="{ row }">{{
          row.kind === 'SELF' ? '车场自营' : '合作商家'
        }}</template></el-table-column
      >
      <el-table-column label="联系人" min-width="130"
        ><template #default="{ row }"
          >{{ row.contact }}<br />{{ row.phone }}</template
        ></el-table-column
      >
      <el-table-column prop="username" label="发券账号" min-width="112" />
      <el-table-column label="券权限" min-width="150"
        ><template #default="{ row }">
          <div v-if="row.maxCents">每张 ≤ ¥{{ (row.maxCents / 100).toFixed(2) }}</div>
          <div v-if="row.allowFree">免费券</div>
        </template></el-table-column
      >
      <el-table-column label="已发 / 限额" width="105"
        ><template #default="{ row }"
          >{{ row.issuedCount }} / {{ row.issueLimit || '不限' }}</template
        ></el-table-column
      >
      <el-table-column label="状态" width="80"
        ><template #default="{ row }"
          ><el-tag :type="row.enabled ? 'success' : 'info'">{{
            row.enabled ? '启用' : '停用'
          }}</el-tag></template
        ></el-table-column
      >
      <el-table-column label="操作" width="170" fixed="right"
        ><template #default="{ row }">
          <el-button link type="primary" @click="edit(row)">编辑</el-button>
          <el-button link type="primary" @click="toggle(row)">{{
            row.enabled ? '停用' : '启用'
          }}</el-button>
          <el-button v-if="allRecords" link type="primary" @click="records(row)"
            >发券记录</el-button
          >
        </template></el-table-column
      >
    </el-table>
    <el-dialog
      v-model="editing"
      append-to-body
      width="min(820px,96vw)"
      :title="form.id ? '编辑商家' : '新增商家'"
      :close-on-click-modal="false"
    >
      <el-form label-width="110px" :disabled="saving" class="shop">
        <el-form-item label="商家名称" required
          ><div
            ><el-input v-model.trim="form.name" maxlength="100" :disabled="!!form.id" /><small
              >登记后不可更改</small
            ></div
          ></el-form-item
        >
        <el-form-item label="联系人" required
          ><el-input v-model.trim="form.contact" maxlength="60"
        /></el-form-item>
        <el-form-item label="联系电话"
          ><el-input v-model.trim="form.phone" maxlength="32"
        /></el-form-item>
        <el-form-item label="商家地址"
          ><el-input v-model.trim="form.address" maxlength="200"
        /></el-form-item>
        <el-form-item label="商家类型"
          ><el-select v-model="form.kind"
            ><el-option label="合作商家" value="PARTNER" /><el-option
              label="车场自营"
              value="SELF" /></el-select
        ></el-form-item>
        <el-form-item label="适用车场">{{ lot }}</el-form-item>
        <el-form-item class="wide" label="发券账号" required>
          <el-input v-if="form.id" :model-value="form.username" disabled />
          <el-select
            v-else
            v-model="form.userId"
            filterable
            placeholder="选择已有商家账号"
            no-data-text="暂无符合条件的账号"
          >
            <el-option
              v-for="a in available"
              :key="a.id"
              :value="a.id"
              :label="a.username + ' · ' + a.nickname"
            />
          </el-select>
          <small
            >请在系统用户管理创建账号、设置密码，授权本车场及“优惠券管理、商家发券”。账号不能同时拥有普通发券、券管理或商家管理权限。绑定后不可换号。</small
          >
        </el-form-item>
        <el-form-item class="wide" label="优惠券类型" required>
          <el-checkbox v-model="fixed">固定金额</el-checkbox>
          <el-checkbox v-model="form.allowFree">免费券</el-checkbox>
        </el-form-item>
        <el-form-item label="单张上限" v-if="fixed">
          <el-input-number v-model="limit" :precision="2" :min="0.01" :max="1000000" /> 元
        </el-form-item>
        <el-form-item label="累计发券上限">
          <el-input-number v-model="form.issueLimit" :min="0" :max="100000000" :precision="0" /> 张
          <small>0 表示不限，撤销和过期券计入累计张数</small>
        </el-form-item>
        <el-form-item class="wide" label="备注"
          ><el-input v-model="form.remark" type="textarea" maxlength="300"
        /></el-form-item>
        <el-form-item class="wide" label="允许发券"
          ><el-switch v-model="form.enabled" /><small>停用不影响已发出的券</small></el-form-item
        >
      </el-form>
      <template #footer
        ><el-button @click="editing = false">取消</el-button
        ><el-button type="primary" :loading="saving" @click="save">保存</el-button></template
      >
    </el-dialog>
  </el-dialog>
</template>
<script setup lang="ts">
import request from '@/config/axios'
import { ElMessage, ElMessageBox } from 'element-plus'
const props = defineProps<{ projectId: number; lot: string; allRecords: boolean }>()
const emit = defineEmits<{ records: [name: string]; refresh: [] }>()
type Shop = {
  id?: number
  revision: number
  name: string
  contact: string
  phone: string
  address: string
  kind: string
  userId?: number
  username?: string
  allowFree: boolean
  maxCents: number
  issuedCount: number
  issueLimit: number
  remark: string
  enabled: boolean
}
type Account = { id: number; username: string; nickname: string }
const fresh = (): Shop => ({
  revision: 0,
  name: '',
  contact: '',
  phone: '',
  address: '',
  kind: 'PARTNER',
  allowFree: false,
  maxCents: 500,
  issuedCount: 0,
  issueLimit: 0,
  remark: '',
  enabled: true
})
const visible = ref(false),
  editing = ref(false),
  saving = ref(false),
  fixed = ref(true),
  limit = ref(5)
const rows = ref<Shop[]>([]),
  accounts = ref<Account[]>([]),
  form = ref(fresh()),
  keyword = ref('')
const base = '/parking/coupon/'
const filtered = computed(() =>
  rows.value.filter((r) => [r.name, r.contact, r.username].join(' ').includes(keyword.value))
)
const available = computed(() =>
  accounts.value.filter((a) => !rows.value.some((r) => r.userId === a.id))
)
async function reload() {
  const params = { projectId: props.projectId }
  rows.value = await request.get({ url: base + 'merchants', params })
}
async function open() {
  keyword.value = ''
  rows.value = []
  visible.value = true
  await reload()
}
defineExpose({ open })
async function edit(row?: Shop) {
  if (!row)
    accounts.value = await request.get({
      url: base + 'accounts',
      params: { projectId: props.projectId }
    })
  form.value = row ? { ...row, allowFree: !!row.allowFree, enabled: !!row.enabled } : fresh()
  fixed.value = form.value.maxCents > 0
  limit.value = form.value.maxCents / 100 || 5
  editing.value = true
}
async function submit(row: Shop) {
  if (saving.value) return
  saving.value = true
  try {
    await request.post({
      url: base + 'merchant',
      data: {
        ...row,
        enabled: !!row.enabled,
        allowFree: !!row.allowFree,
        projectId: props.projectId
      }
    })
    editing.value = false
    ElMessage.success('商家资料已保存')
    await reload()
    emit('refresh')
  } finally {
    saving.value = false
  }
}
function save() {
  if (!form.value.name || !form.value.contact || !form.value.userId)
    return ElMessage.warning('请填写商家名称、联系人并绑定发券账号')
  if (!fixed.value && !form.value.allowFree) return ElMessage.warning('请选择可发券种')
  if ((fixed.value && !limit.value) || form.value.issueLimit == null)
    return ElMessage.warning('请填写发券上限')
  return submit({ ...form.value, maxCents: fixed.value ? Math.round(limit.value * 100) : 0 })
}
async function toggle(row: Shop) {
  if (
    row.enabled &&
    !(await ElMessageBox.confirm(
      '停用后该商家不能再发券，已发优惠券仍有效。',
      '停用' + row.name
    ).catch(() => false))
  )
    return
  await submit({ ...row, enabled: !row.enabled })
}
function records(row: Shop) {
  visible.value = false
  emit('records', row.name)
}
</script>
<style scoped>
.tools {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: 16px;
}
.tools b {
  margin-right: auto;
}
.shop {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 10px;
}
.wide {
  grid-column: 1/-1;
}
small {
  display: block;
  color: var(--el-text-color-secondary);
  line-height: 1.6;
  margin-top: 5px;
}
@media (max-width: 680px) {
  .shop {
    grid-template-columns: 1fr;
  }
  .tools {
    flex-wrap: wrap;
  }
}
</style>

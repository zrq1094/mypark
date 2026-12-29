<template>
  <ContentWrap>
    <div class="toolbar">
      <ProjectSelect
        :model-value="project"
        :projects="projects"
        class="w-240px"
        placeholder="选择车场"
        @update:model-value="select"
      />
      <el-input
        v-model.trim="filter"
        clearable
        placeholder="商家、券名、车牌、券码或订单号"
        style="width: 260px"
      />
      <el-button @click="load">刷新</el-button>
      <el-button v-if="canShops" :disabled="!project" @click="shops?.open()">商家管理</el-button>
      <el-button v-if="canIssue" type="primary" :disabled="!project || !!block" @click="open"
        >发放优惠券</el-button
      >
    </div>
    <Merchants
      v-if="project && canShops"
      :key="project"
      ref="shops"
      :project-id="project"
      :lot="projects.find((x) => x.id === project)?.name || ''"
      :all-records="canManage"
      @refresh="load"
      @records="showRecords"
    />
    <el-alert
      v-if="mine || block"
      :closable="false"
      :type="block ? 'warning' : 'info'"
      style="margin-bottom: 16px"
    >
      {{
        mine
          ? mine.name +
            ' · 累计已发 ' +
            mine.issuedCount +
            ' / ' +
            (mine.issueLimit || '不限') +
            ' 张　'
          : ''
      }}{{ block }}
    </el-alert>
    <el-table :data="filtered.slice((page - 1) * 20, page * 20)" stripe>
      <el-table-column label="发券商家" min-width="125"
        ><template #default="{ row }">{{
          row.merchantName || '车场发券'
        }}</template></el-table-column
      >
      <el-table-column label="优惠券" min-width="160"
        ><template #default="{ row }">
          <b>{{ row.name }}</b
          ><br />{{ row.amount == null ? '免费券' : '抵扣 ¥' + (row.amount / 100).toFixed(2) }}
        </template></el-table-column
      >
      <el-table-column label="适用车牌 / 单次券码" min-width="210"
        ><template #default="{ row }">
          {{ row.plate || '凭码使用' }}<br /><el-button
            link
            type="primary"
            @click="showCode(row.code)"
            >{{ row.code.slice(0, 8) }}… 查看券码</el-button
          >
        </template></el-table-column
      >
      <el-table-column label="有效期（北京时间）" min-width="176"
        ><template #default="{ row }"
          >{{ date(row.starts) }}<br />至 {{ date(row.ends) }}</template
        ></el-table-column
      >
      <el-table-column label="状态" width="105"
        ><template #default="{ row }"
          ><el-tag>{{ status(row) }}</el-tag></template
        ></el-table-column
      >
      <el-table-column label="发放人 / 发放时间" min-width="168"
        ><template #default="{ row }"
          >账号 #{{ row.issuer }}<br />{{ date(row.issued) }}</template
        ></el-table-column
      >
      <el-table-column label="抵扣记录" min-width="225"
        ><template #default="{ row }">
          <template v-if="row.state"
            >{{ states[row.state] }} ¥{{ (row.discount / 100).toFixed(2) }} · 订单 #{{ row.orderId
            }}<br />操作人 #{{ row.operatorId }} · {{ date(row.finished || row.applied) }}</template
          >
          <template v-else>—</template>
        </template></el-table-column
      >
      <el-table-column v-if="canManage" label="操作" fixed="right" width="135"
        ><template #default="{ row }">
          <template v-if="row.status !== 'REVOKED' && !row.locked">
            <el-button
              link
              type="primary"
              @click="change(row, row.status === 'ENABLED' ? 'DISABLED' : 'ENABLED')"
              >{{ row.status === 'ENABLED' ? '停用' : '启用' }}</el-button
            >
            <el-button link type="danger" @click="change(row, 'REVOKED')">撤销</el-button>
          </template>
        </template></el-table-column
      >
    </el-table>
    <el-pagination
      v-model:current-page="page"
      :page-size="20"
      :total="filtered.length"
      layout="total, prev, pager, next"
    />
    <el-dialog v-model="visible" title="发放优惠券" width="480px" :close-on-click-modal="false">
      <el-form label-width="90px" :disabled="saving">
        <el-form-item label="适用车场">{{
          projects.find((x) => x.id === project)?.name
        }}</el-form-item>
        <el-form-item v-if="mine" label="发券商家">{{ mine.name }}</el-form-item>
        <el-form-item label="券名称" required
          ><el-input v-model.trim="form.name" maxlength="100"
        /></el-form-item>
        <el-form-item label="车牌号码"
          ><el-input
            v-model.trim="form.plate"
            maxlength="24"
            placeholder="留空则生成不绑定车牌的单次券码"
        /></el-form-item>
        <el-form-item label="抵扣规则"
          ><el-radio-group v-model="form.free"
            ><el-radio :disabled="mine?.maxCents === 0" :value="false">固定金额</el-radio
            ><el-radio :disabled="!!mine && !mine.allowFree" :value="true"
              >免费券</el-radio
            ></el-radio-group
          ></el-form-item
        >
        <el-form-item v-if="!form.free" label="金额（元）"
          ><el-input-number v-model="form.amount" :precision="2" :min="0.01" :max="maximum" />
          <small v-if="mine">单张上限 ¥{{ maximum.toFixed(2) }}</small>
        </el-form-item>
        <el-form-item label="生效时间"
          ><el-date-picker v-model="form.start" type="datetime" :clearable="false"
        /></el-form-item>
        <el-form-item label="截止时间"
          ><el-date-picker v-model="form.end" type="datetime" :clearable="false"
        /></el-form-item>
      </el-form>
      <template #footer
        ><el-button @click="visible = false">取消</el-button
        ><el-button type="primary" :loading="saving" @click="issue">确认发放</el-button></template
      >
    </el-dialog>
  </ContentWrap>
</template>
<script setup lang="ts">
import request from '@/config/axios'
import { generateUUID } from '@/utils'
import { ElMessage, ElMessageBox } from 'element-plus'
import { projectOptions, type CatalogItem } from '@/api/parking/catalog'
import { checkPermi } from '@/utils/permission'
import ProjectSelect from '../components/ProjectSelect.vue'
defineOptions({ name: 'ParkingCoupons' })
import Merchants from './Merchants.vue'
const shops = ref<InstanceType<typeof Merchants>>()
const canShops = checkPermi(['parking:merchant:manage'])
const operator = checkPermi(['parking:coupon:issue'])
const mine = ref<{
  name: string
  enabled: boolean
  issueLimit: number
  issuedCount: number
  maxCents: number
  allowFree: boolean
}>()
const maximum = computed(() => (mine.value ? mine.value.maxCents / 100 : 1000000))
const block = computed(() => {
  if (!mine.value)
    return !operator && canIssue && project.value ? '请联系车场管理员绑定商家账号' : ''
  if (!mine.value.enabled) return '商家已停用'
  return mine.value.issueLimit && mine.value.issuedCount >= mine.value.issueLimit
    ? '发券张数已达上限'
    : ''
})
const canIssue = operator || checkPermi(['parking:merchant:issue']),
  canManage = checkPermi(['parking:coupon:manage'])
const states: Record<string, string> = { RESERVED: '已锁定', USED: '已核销', RELEASED: '已释放' }
type Row = {
  id: number
  name: string
  code: string
  plate?: string
  orderId?: number
  status: string
  state: string
  starts: number
  ends: number
  merchantName?: string
  locked?: string
}
const project = ref<number>(),
  projects = ref<CatalogItem[]>([]),
  rows = ref<Row[]>([]),
  filter = ref(''),
  page = ref(1)
const visible = ref(false),
  saving = ref(false)
const fresh = () => ({
  name: '',
  plate: '',
  free: false,
  amount: 5,
  start: new Date(),
  end: new Date(Date.now() + 86400000 * 7),
  requestId: generateUUID()
})
const form = ref(fresh())
const filtered = computed(() =>
  rows.value.filter((r) =>
    [r.merchantName, r.name, r.code, r.plate, r.orderId]
      .join(' ')
      .toUpperCase()
      .includes(filter.value.toUpperCase())
  )
)
watch(filter, () => (page.value = 1))
const date = (v: number) =>
  new Date(v).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false })
function status(r: Row) {
  if (r.locked) return states[r.locked]
  if (r.status !== 'ENABLED') return r.status === 'REVOKED' ? '已撤销' : '已停用'
  return Date.now() >= r.ends ? '已过期' : Date.now() < r.starts ? '未生效' : '可使用'
}
const base = '/parking/coupon/'
async function load() {
  const id = project.value
  if (!id) return
  const data = await request.get<Row[]>({ url: base + 'list', params: { projectId: id } })
  const profile = await request.get({ url: base + 'mine', params: { projectId: id } })
  if (id === project.value) {
    rows.value = data
    mine.value = profile?.name ? profile : undefined
  }
}
function showRecords(name: string) {
  filter.value = name
  void load()
}
function select(id?: number) {
  mine.value = undefined
  filter.value = ''
  project.value = id
  rows.value = []
  page.value = 1
  void load()
}
onMounted(async () => {
  projects.value = await projectOptions()
  select(projects.value[0]?.id)
})
function open() {
  form.value = fresh()
  form.value.free = mine.value?.maxCents === 0
  form.value.amount = Math.min(maximum.value, 5)
  visible.value = true
}
function showCode(code: string) {
  void ElMessageBox.alert(code, '单次券码', { confirmButtonText: '关闭' }).catch(() => {})
}
async function issue() {
  const f = form.value
  if (!f.name || (!f.free && !f.amount) || !(f.start < f.end))
    return ElMessage.warning('请填写券名称、抵扣金额和有效期')
  saving.value = true
  try {
    const code = await request.post<string>({
      url: base + 'issue',
      data: {
        ...f,
        projectId: project.value,
        amount: f.free ? null : Math.round(f.amount * 100),
        start: f.start.getTime(),
        end: f.end.getTime()
      }
    })
    visible.value = false
    filter.value = ''
    page.value = 1
    showCode(code)
    await load()
  } finally {
    saving.value = false
  }
}
async function change(row: Row, status: string) {
  const projectId = project.value
  if (
    status === 'REVOKED' &&
    !(await ElMessageBox.confirm('撤销后无法恢复，确认撤销这张券？', '撤销优惠券').catch(
      () => false
    ))
  )
    return
  await request.post({ url: base + 'change', data: { projectId, id: row.id, status } })
  await load()
}
</script>
<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}
.el-pagination {
  justify-content: flex-end;
  margin-top: 16px;
}
</style>

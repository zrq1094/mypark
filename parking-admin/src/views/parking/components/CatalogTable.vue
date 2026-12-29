<template>
  <section class="parking-catalog">
    <header class="catalog-heading">
      <div>
        <h1>{{ title }}</h1>
        <p>{{ descriptions[kind] }}</p>
      </div>
      <el-button v-if="can('create')" type="primary" @click="open()">
        <Icon icon="ep:plus" class="mr-5px" /> 新增{{ label }}
      </el-button>
    </header>

    <ContentWrap>
      <el-form inline :model="filter" @submit.prevent="search">
        <el-form-item v-if="kind !== 'project'" label="所属车场">
          <ProjectSelect v-model="filter.projectId" :projects="projects" placeholder="全部车场" class="w-200px" />
        </el-form-item>
        <el-form-item :label="nameLabel">
          <el-input v-model="filter.name" :placeholder="'输入' + nameLabel" clearable maxlength="128" class="w-200px" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="filter.enabled" placeholder="全部状态" clearable class="w-130px">
            <el-option label="启用" :value="true" />
            <el-option label="停用" :value="false" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button native-type="submit" type="primary">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>

      <el-table class="catalog-list" border show-overflow-tooltip v-loading="loading" :data="items" row-key="id" empty-text="暂无符合条件的资料">
        <el-table-column :label="nameLabel" prop="name" min-width="99" />
        <el-table-column :label="codeLabel" prop="code" :min-width="kind === 'device' ? 175 : 96" show-overflow-tooltip />
        <el-table-column v-if="kind === 'project'" label="项目名称" min-width="120">
          <template #default="{ row }">{{ owners.find(item => item.id === row.ownerProjectId)?.name ?? '—' }}</template>
        </el-table-column>
        <template v-if="kind === 'area'">
          <el-table-column prop="capacity" label="车位数" width="95" />
          <el-table-column label="区域类型" width="105">
            <template #default="{ row }">{{ row.areaKind === 'INNER' ? '内场' : '外场' }}</template>
          </el-table-column>
        </template>
        <el-table-column v-if="kind !== 'project'" label="所属车场" min-width="94">
          <template #default="{ row }">{{ projects.find((project) => project.id === row.projectId)?.name ?? row.projectId }}</template>
        </el-table-column>
        <el-table-column v-if="kind === 'device'" label="所属车道" prop="laneName" min-width="112" show-overflow-tooltip>
          <template #default="{ row }">{{ row.laneName || '—' }}</template>
        </el-table-column>
        <template v-if="kind === 'project'">
          <el-table-column prop="capacity" label="车位" width="85" align="right" />
          <el-table-column prop="address" label="车场地址" min-width="165" show-overflow-tooltip />
          <el-table-column label="车场经度" prop="longitude" min-width="92" />
          <el-table-column label="车场纬度" prop="latitude" min-width="92" />
        </template>



        <el-table-column v-if="kind === 'lane'" label="方向" width="85">
          <template #default="{ row }">{{ row.direction === 'ENTRY' ? '入口' : '出口' }}</template>
        </el-table-column>
        <template v-if="kind === 'device'">
          <el-table-column label="品牌" min-width="64">
            <template #default="{ row }">{{ brands.find(item => item.code === row.brand)?.name || row.brand }}</template>
          </el-table-column>
          <el-table-column label="板卡" min-width="108">
            <template #default="{ row }">{{ boards.find(b => b.code === row.boardType)?.name || row.boardType || '无板卡' }}</template>
          </el-table-column>
          <el-table-column label="型号" prop="model" min-width="70" />
          <el-table-column prop="protocolVersion" label="协议" width="54" />
          <el-table-column label="最后心跳" min-width="140">
            <template #default="{ row }">{{ eventTime(row.lastHeartbeat) }}</template>
          </el-table-column>
          <el-table-column label="在线状态" width="66">
            <template #default="{ row }">
              <el-tag :type="row.online ? 'success' : 'danger'">{{ row.online ? '在线' : '离线' }}</el-tag>
            </template>
          </el-table-column>
        </template>
        <el-table-column label="状态" width="60">
          <template #default="{ row }"><el-tag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '停用' }}</el-tag></template>
        </el-table-column>
        <el-table-column label="操作" :width="kind === 'lane' ? (canConfigureGate ? 296 : 220) : kind === 'device' ? 194 : kind === 'project' ? 216 : 130" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="open(row.id, true)">查看</el-button>
            <el-button v-if="can('update')" link type="primary" @click="open(row.id)">编辑</el-button>
            <el-button v-if="kind === 'project' && can('update')" link type="primary"
              @click="settingsDialog?.open(row)">车场设置</el-button>
            <el-button v-if="kind === 'lane'" link type="primary"
              @click="qrDialog?.open(row, projects.find(p => p.id === row.projectId)?.name)">车道二维码</el-button>
            <el-button v-if="kind === 'lane' && canConfigureGate" link type="primary"
              @click="openGateSettings(row)">设置</el-button>
            <el-button v-if="kind === 'device' && (row.brand === 'HX' || row.brand === 'VZ' || row.brand === 'QY')" link type="primary"
              @click="cameraDialog?.open(row)">更多设置</el-button>
            <el-button v-if="can('delete')" link type="danger" :disabled="deleting" @click="removeRow(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <Pagination v-model:page="filter.pageNo" v-model:limit="filter.pageSize" :total="total" @pagination="load" />
    </ContentWrap>

    <Dialog v-model="visible" :title="dialogTitle" :width="kind === 'device' ? 'min(780px, 95vw)' : '560px'">
      <el-form ref="form" :class="{ 'device-form': kind === 'device' }" :model="draft" :disabled="readOnly" label-width="105px" @submit.prevent>
        <el-form-item v-if="kind === 'project'" label="项目名称" prop="ownerProjectId"
          :rules="[{ required: true, message: '请选择项目名称' }]">
          <el-select v-model="draft.ownerProjectId" filterable placeholder="请选择项目名称" class="w-full">
            <el-option v-for="item in owners" :key="item.id" :label="item.name" :value="item.id" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="kind !== 'project'" label="所属车场" prop="projectId" required>
          <ProjectSelect v-model="draft.projectId" :projects="projects" :disabled="readOnly || (locked && kind === 'area')" placeholder="请选择车场"
            class="w-full" @change="changeProject" />
        </el-form-item>
        <el-form-item v-if="kind === 'lane'" label="区域" prop="areaId" required>
          <el-select v-model="draft.areaId" filterable :disabled="!draft.projectId || readOnly" placeholder="请选择区域" class="w-full">
            <el-option v-for="area in parents" :key="area.id" :label="area.name" :value="area.id" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="kind === 'device'" label="通道" prop="laneId" required>
          <el-select v-model="draft.laneId" filterable :disabled="readOnly || !draft.projectId" placeholder="请选择通道" class="w-full">
            <el-option v-for="lane in parents" :key="lane.id" :label="lane.name" :value="lane.id" />
          </el-select>
        </el-form-item>
        <el-form-item :label="nameLabel" prop="name" :rules="[{ required: true, message: '请输入' + nameLabel, whitespace: true }]">
          <el-input v-model="draft.name" maxlength="128" />
        </el-form-item>
        <el-form-item v-if="kind === 'project'" label="车场编号">
          <el-input :model-value="draft.code" disabled placeholder="保存时自动生成四位编号" />
        </el-form-item>
        <el-form-item v-else :label="codeLabel" prop="code"
          :rules="[{ required: true, pattern: kind === 'lane' ? /^[0-9]{1,64}$/ : /^[A-Za-z0-9_-]{1,64}$/, message: kind === 'lane' ? '请输入数字车道编号' : '请输入 1–64 位字母、数字、连字符或下划线' }]">
          <el-input v-model.trim="draft.code" maxlength="64" :placeholder="kind === 'device' ? '请输入摄像机 UID' : kind === 'lane' ? '请输入数字车道编号' : ''" />
        </el-form-item>
        <template v-if="kind === 'project'">
          <el-form-item label="车位容量" prop="capacity" required>
            <el-input-number v-model="draft.capacity" :min="0" :max="100000" :precision="0" />
          </el-form-item>
          <RegionAddress v-if="visible" v-model="draft.address" label="车场地址"
            placeholder="请输入街道、门牌号或停车场入口" />
          <el-form-item label="车场经度" :error="longitudeError">
            <el-input v-model="longitude" placeholder="请输入经度（-180 至 180）" clearable />
          </el-form-item>
          <el-form-item label="车场纬度" :error="latitudeError">
            <el-input v-model="latitude" placeholder="请输入纬度（-90 至 90）" clearable />
          </el-form-item>
          <el-form-item v-if="!readOnly">
            <a class="map-link" href="https://lbs.qq.com/getPoint" target="_blank" rel="noopener noreferrer">腾讯地图拾取坐标 ↗</a>
          </el-form-item>
        </template>
        <template v-if="kind === 'area'">
          <el-form-item label="车位数" prop="capacity" required>
            <el-input-number v-model="draft.capacity" :min="0" :max="100000" :precision="0" />
          </el-form-item>
          <el-form-item label="区域类型" prop="areaKind" required>
            <el-radio-group v-model="draft.areaKind">
              <el-radio value="INNER">内场</el-radio>
              <el-radio value="OUTER">外场</el-radio>
            </el-radio-group>
          </el-form-item>
        </template>
        <el-form-item v-if="kind === 'lane'" label="OSS 服务" prop="ossServiceId">
          <el-select v-model="draft.ossServiceId" filterable placeholder="不使用 OSS" class="w-full">
            <el-option label="不使用 OSS" :value="0"/>
            <el-option v-for="oss in services" :key="oss.id" :value="oss.id" :label="ossLabel(oss.id)" :disabled="!oss.enabled"/>
          </el-select>
          <small v-if="!services.some(s=>s.enabled)">请先在系统维护的 OSS 服务配置中新增或启用服务</small>
        </el-form-item>
        <el-form-item v-if="kind === 'lane'" label="车道方向" prop="direction" required>
          <el-select v-model="draft.direction">
            <el-option label="入口" value="ENTRY" /><el-option label="出口" value="EXIT" />
          </el-select>
        </el-form-item>
        <template v-if="kind === 'device'">
          <el-form-item label="设备品牌" prop="brand" required>
            <el-select v-model="draft.brand" :disabled="readOnly" @change="selectBrand">
              <el-option v-for="brand in brands" :key="brand.code" :value="brand.code"
                :label="brand.name + (brand.pending ? ' · 待适配' : '')" />
            </el-select>
          </el-form-item>
          <el-form-item label="板卡" prop="boardType" required>
            <el-select v-model="draft.boardType" placeholder="请选择控制板卡">
              <el-option v-for="board in boards" :key="board.code" :value="board.code"
                :disabled="board.code !== 'NONE' && draft.brand !== 'HX' && draft.brand !== 'VZ' && draft.brand !== 'QY'"
                :label="board.name" />
            </el-select>
            <span v-if="draft.boardType === 'S100' || draft.boardType === 'FK'" class="text-12px text-secondary">
              保存后可在「更多设置」中配置 RS485 屏显和语音。
            </span>
            <span v-else-if="draft.brand !== 'HX' && draft.brand !== 'VZ' && draft.brand !== 'QY'" class="text-12px text-secondary">S100 和方控支持华夏、臻识和芊熠相机。</span>
          </el-form-item>



          <el-form-item v-if="draft.brand === 'HX'" class="wide" label="相机加密密码">
            <el-input v-model="draft.cameraPassword" type="password" autocomplete="new-password"
              :disabled="draft.clearCameraPassword" maxlength="128"
              :placeholder="draft.cameraPasswordSet ? '已设置，留空保留原密码' : '选填，仅供华夏连接验证使用'" />
            <el-checkbox v-if="draft.cameraPasswordSet" v-model="draft.clearCameraPassword"
              @change="draft.cameraPassword = undefined">清除密码并停止验证应答</el-checkbox>
            <small>请填写与相机端一致的加密密码。系统使用密码和相机上报的数据计算签名。</small>
          </el-form-item>
          <el-form-item class="wide" label="视频播放链接" prop="webrtcUrl"
            :rules="[{ validator: validatePlaybackUrl, trigger: 'blur' }]">
            <el-input v-model.trim="draft.webrtcUrl" clearable autocomplete="off"
              placeholder="选填，如 webrtc://media.example.com/live/cam01" />
          </el-form-item>
          <el-form-item label="设备型号"><el-input v-model="draft.model" maxlength="64" /></el-form-item>

          <el-form-item label="固件版本"><el-input v-model="draft.firmwareVersion" maxlength="64" /></el-form-item>



          <el-form-item label="相机位置" prop="position" required>
            <el-select v-model="draft.position">
              <el-option label="主识别相机" value="PRIMARY" /><el-option label="辅助识别相机" value="AUXILIARY" />
            </el-select>
          </el-form-item>
        </template>
        <el-form-item label="启用"><el-switch v-model="draft.enabled" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">{{ readOnly ? '关闭' : '取消' }}</el-button>
        <el-button v-if="!readOnly" type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </Dialog>
    <ProjectSettingsDialog v-if="kind === 'project'" ref="settingsDialog" />
    <LaneQrDialog v-if="kind === 'lane'" ref="qrDialog" />
    <LaneGateDialog v-if="kind === 'lane' && canConfigureGate" ref="gateDialog" />
    <HuaxiaCommands v-if="kind === 'device'" ref="cameraDialog" />
    <DeviceDetails v-if="kind === 'device'" v-model:open="detailsOpen" :device-id="detailId" />
  </section>
</template>

<script setup lang="ts">
import ProjectSettingsDialog from './ProjectSettingsDialog.vue'
const settingsDialog = ref<InstanceType<typeof ProjectSettingsDialog>>()
import type { FormInstance } from 'element-plus'
import { ossOptions, type OssOption } from '@/api/parking/oss'
import { catalogDetail, catalogPage, deleteCatalog, ownerProjects, type OwnerProject, projectOptions, saveCatalog } from '@/api/parking/catalog'
import type { CatalogDraft, CatalogItem, CatalogQuery, Kind } from '@/api/parking/catalog'
import RegionAddress from '@/components/RegionAddress/index.vue'
import { checkPermi } from '@/utils/permission'
import ProjectSelect from './ProjectSelect.vue'
import LaneQrDialog from './LaneQrDialog.vue'
import LaneGateDialog from './LaneGateDialog.vue'
import HuaxiaCommands from './HuaxiaCommands.vue'
import DeviceDetails from './DeviceDetails.vue'
import { eventTime } from '@/api/parking/devices'

const props = defineProps<{ kind: Kind; title: string; label: string }>()
const descriptions: Record<Kind, string> = {
  project: '维护车场名称、编号、车位容量及地理位置。',
  area: '维护停车场内的区域，并为通道建立归属。',
  lane: '设置各区域的入口与出口。',
  device: '维护车牌识别设备档案、通道绑定及 MQTT 标识。'
}
const nameLabel = computed(() => props.kind === 'project' ? '车场名称' : '名称')
const codeLabel = computed(() => props.kind === 'project' ? '车场编号' : props.kind === 'device' ? '设备编号' : props.kind === 'lane' ? '车道编号' : '编码')
const message = useMessage()
const items = ref<CatalogItem[]>([])
const projects = ref<CatalogItem[]>([])
const canConfigureGate = computed(() => checkPermi(['parking:lane:gate-config']))
const cameraDialog = ref<InstanceType<typeof HuaxiaCommands>>()
const qrDialog = ref<InstanceType<typeof LaneQrDialog>>()
const gateDialog = ref<InstanceType<typeof LaneGateDialog>>()
function openGateSettings(row: CatalogItem) {
  gateDialog.value?.open(row, projects.value.find(item => item.id === row.projectId)?.name ?? '')
}
const services = ref<OssOption[]>([])
function ossLabel(id?:number) {
  if (!id) return '不使用 OSS'
  const service=services.value.find(s=>s.id===id)
  return service ? service.name + (service.enabled ? '' : '（停用）') : '服务 #' + id
}
async function loadOss() {
  services.value = await ossOptions()
}
const owners = ref<OwnerProject[]>([])
async function loadOwners() {
  owners.value = await ownerProjects()
}
const parents = ref<CatalogItem[]>([])
const loading = ref(false)
const saving = ref(false)
const total = ref(0)
const filter = reactive<CatalogQuery>({ pageNo: 1, pageSize: 10 })
const form = ref<FormInstance>()
const visible = ref(false)
const readOnly = ref(false)
const detailsOpen = ref(false)
const detailId = ref<number>()
const draft = ref<CatalogDraft>(defaults())

function validatePlaybackUrl(_rule: unknown, value: string | undefined, done: (error?: Error) => void) {
  const url = value?.trim()
  if (!url) return done()
  if (url.length > 2048) return done(new Error('播放链接不能超过 2048 个字符'))
  try {
    const parsed = new URL(url)
    if (/^(?:https?|webrtcs?|wss?):\/\/[^/]/i.test(url) && parsed.hostname &&
        !parsed.username && !parsed.password && parsed.port !== '0' && !/[\s\\]/.test(url)) {
      return done()
    }
  } catch {
    // Avoid echoing stream tokens in validation errors.
  }
  done(new Error('请填写完整的 WebRTC、HTTP(S) 或 WS(S) 链接，不含用户名和密码'))
}
watch(visible, open => {
  if (!open) {
    draft.value.cameraPassword = undefined
    draft.value.webrtcUrl = undefined
  }
})
const locked = computed(() => Boolean(draft.value.id))
const dialogTitle = computed(() => (readOnly.value ? '查看' : locked.value ? '编辑' : '新增') + props.label)
let queryRevision = 0
let parentRevision = 0

const boards = [
  { code: 'NONE', name: '无板卡' },
  { code: 'S100', name: 'S100 控制卡' },
  { code: 'FK', name: '方控' }
] as const
const brands = [
  { code: 'HX', name: '华夏', version: '1.21' },
  { code: 'QY', name: '芊熠', version: '4.23' },
  { code: 'VZ', name: '臻识', version: '1.0' },
  { code: 'SFM', name: 'SFM', pending: true },
  { code: 'GENERIC', name: '通用 MQTT', version: '1.0' },
  { code: 'SIMULATOR', name: '虚拟相机', version: '1.0' }
]
function selectBrand(code: string) {
  if (code !== 'HX' && code !== 'VZ' && code !== 'QY') draft.value.boardType = 'NONE'
  draft.value.cameraPassword = undefined
  draft.value.clearCameraPassword = false
  draft.value.protocolVersion = brands.find(item => item.code === code)?.version || '1.0'
  draft.value.clientId = draft.value.code
}
watch(() => draft.value.code, code => {
  if (draft.value.brand === 'HX' || draft.value.brand === 'VZ' || draft.value.brand === 'QY') draft.value.clientId = code
})

function defaults(): CatalogDraft {
  return {
    name: '', code: '', enabled: true, capacity: 0, timezone: 'Asia/Shanghai',
    direction: 'ENTRY', brand: 'SIMULATOR', boardType: 'NONE', protocolVersion: '1.0', position: 'PRIMARY'
  }
}

function can(action: 'create' | 'update' | 'delete') {
  return checkPermi(['parking:' + props.kind + ':' + action])
}

const deleting = ref(false)
async function removeRow(row: CatalogItem) {
  if (deleting.value) return
  deleting.value = true
  try {
    const confirmed = await message.confirm('确定删除' + props.label + '「' + row.name + '」（' + row.code + '）吗？')
      .then(() => true, () => false)
    if (!confirmed) return
    await deleteCatalog(props.kind, row.id)
    message.success('删除成功')
    if (items.value.length === 1 && filter.pageNo > 1) filter.pageNo--
    await load()
  } finally {
    deleting.value = false
  }
}

async function load() {
  const revision = ++queryRevision
  loading.value = true
  try {
    const page = await catalogPage(props.kind, filter)
    if (revision !== queryRevision) return
    items.value = page.list
    total.value = page.total
  } finally {
    if (revision === queryRevision) loading.value = false
  }
}

function search() {
  filter.pageNo = 1
  return load()
}

function reset() {
  filter.name = undefined
  filter.projectId = undefined
  filter.enabled = undefined
  return search()
}

async function loadParents(projectId?: number) {
  const revision = ++parentRevision
  parents.value = []
  if (!projectId || (props.kind !== 'lane' && props.kind !== 'device')) return
  const kind = props.kind === 'lane' ? 'area' : 'lane'
  const list: CatalogItem[] = []
  for (let pageNo = 1; ; pageNo++) {
    const result = await catalogPage(kind, { projectId, pageNo, pageSize: 100 })
    if (revision !== parentRevision) return
    list.push(...result.list)
    if (!result.list.length || list.length >= result.total) break
  }
  parents.value = list
}

function changeProject(projectId?: number) {
  draft.value.areaId = undefined
  draft.value.laneId = undefined
  return loadParents(projectId)
}

const longitude = ref('')
const latitude = ref('')
const longitudeError = computed(() => coordinateError(longitude.value, 180))
const latitudeError = computed(() => coordinateError(latitude.value, 90))

function coordinateError(value: string, limit: number) {
  const text = value.trim()
  if (!text) return ''
  return /^-?\d{1,3}(\.\d{1,8})?$/.test(text) && Math.abs(Number(text)) <= limit
    ? '' : '请输入 -' + limit + ' 至 ' + limit + ' 的数字，最多 8 位小数'
}

function applyLocation() {
  const lng = longitude.value.trim()
  const lat = latitude.value.trim()
  if (longitudeError.value || latitudeError.value) return false
  if (!!lng !== !!lat) {
    message.warning('请同时填写经度和纬度，或同时留空')
    return false
  }
  const address = draft.value.address ?? ''
  if (address.length > 255) {
    message.warning('车场地址总长度不能超过 255 个字符')
    return false
  }
  Object.assign(draft.value, {
    address,
    longitude: lng ? Number(lng) : undefined,
    latitude: lat ? Number(lat) : undefined,
    clearCoordinates: !lng
  })
  return true
}

async function open(id?: number, details = false) {
  if (details && id && props.kind === 'device') {
    detailId.value = id
    detailsOpen.value = true
    return
  }
  if (props.kind === 'project') await loadOwners()
  readOnly.value = details
  draft.value = id ? await catalogDetail(props.kind, id) : { ...defaults(), projectId: filter.projectId }
  if (props.kind === 'lane') {
    await loadOss()
    draft.value.ossServiceId ??= 0
  }
  if (props.kind === 'device') {
    draft.value.boardType ??= 'NONE'
    draft.value.webrtcUrl ??= ''
  }
  if (!id && props.kind === 'area') draft.value.areaKind = 'OUTER'
  if (!id && props.kind === 'project' && owners.value.length === 1) draft.value.ownerProjectId = owners.value[0].id
  longitude.value = draft.value.longitude?.toString() ?? ''
  latitude.value = draft.value.latitude?.toString() ?? ''
  await loadParents(draft.value.projectId)
  visible.value = true
}

async function submit() {
  if (props.kind === 'project' && !applyLocation()) return
  if (!form.value || !(await form.value.validate().catch(() => false))) return
  saving.value = true
  try {
    await saveCatalog(props.kind, draft.value)
    message.success('保存成功')
    visible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

onMounted(() => {

  if (props.kind === 'project') void loadOwners()
  else void projectOptions().then((options) => (projects.value = options))
  void load()
})
</script>

<style scoped>
.device-form { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); column-gap: 16px; max-height: 65vh; overflow-y: auto; padding: 4px 12px 0 0; }
.device-form .wide { grid-column: 1 / -1; }
.device-form small { line-height: 18px; color: var(--el-text-color-secondary); }
@media (max-width: 720px) { .device-form { grid-template-columns: minmax(0,1fr); } }
.catalog-list { font-size: 12px; --el-table-header-bg-color: var(--el-fill-color); --el-table-header-text-color: var(--el-text-color-primary); }
.catalog-list :deep(.cell) { padding-inline: 5px; white-space: nowrap; line-height: 22px; }
.catalog-list :deep(.el-button) { font-size: 12px; }
.catalog-list :deep(.el-button + .el-button) { margin-left: 4px; }
.parking-catalog { min-width: 0; }
.map-link { color: var(--el-color-primary); font-size: 13px; }
.catalog-heading {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  padding: 8px 0 18px;
}
h1 { margin: 0; font-size: 25px; color: var(--el-text-color-primary); font-weight: 650; }
p { margin: 8px 0 0; color: var(--el-text-color-secondary); font-size: 14px; }
@media (max-width: 660px) { .catalog-heading { align-items: flex-start; flex-wrap: wrap; } }
</style>

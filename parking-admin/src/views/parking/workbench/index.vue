<template>
  <Teleport to="body">
    <section v-if="active" class="desk" :class="{ folded }" @keydown.esc="zoom = false">
      <header class="bar">
        <button aria-label="切换项目栏" @click="folded = !folded"
          ><Icon icon="ep:fold" :size="20"
        /></button>
        <strong>收费工作台</strong>
        <div class="stats" aria-label="车场概况">
          <span class="stats-title">车场概况</span>
          <span>总车位 <b>{{ spaces?.capacity ?? project?.capacity ?? '—' }}</b></span>
          <span>剩余车位 <b>{{ spaces?.remainingSpaces ?? '—' }}</b></span>
          <span>在线车道 <b>{{ lanes.filter(l => l.online).length }} / {{ lanes.length }}</b></span>
          <span>待付款车道 <b>{{ lanes.filter(l => l.orderStatus === 'UNPAID').length }}</b></span>
        </div>
        <time>{{ clock }}</time>
        <button @click="init"><Icon icon="ep:refresh" />刷新</button>
        <button
          v-if="checkPermi(['parking:exception:query'])"
          @click="router.push('/parking/sessions/exceptions')"
          ><Icon icon="ep:warning" />异常记录</button
        >
        <button @click="fullscreen"><Icon icon="ep:full-screen" />全屏</button>
        <button @click="router.push({ name: 'Index' })"><Icon icon="ep:house" />管理后台</button>
        <span class="account" :title="accountName">
          <Icon icon="ep:user" :size="16" /><span>{{ accountName }}</span>
        </span>
      </header>
      <aside>
        <h3
          >项目名称 <small>{{ groups.length }} 个项目</small></h3
        >
        <input
          v-model.trim="keyword"
          type="search"
          placeholder="搜索项目或车场"
          aria-label="搜索项目或车场"
        />
        <div class="tree">
          <div v-for="group in groups" :key="group.id">
            <button class="owner" @click="closed[group.id] = !closed[group.id]">
              <Icon :icon="closed[group.id] ? 'ep:arrow-right' : 'ep:arrow-down'" /><Icon
                icon="ep:office-building"
              />
              <span :title="group.name">{{ group.name }}</span>
            </button>
            <div v-show="!closed[group.id]" v-for="lot in group.lots" :key="lot.id">
              <button
                class="lot"
                :class="{ current: lot.id === projectId }"
                @click="selectLot(lot.id)"
              >
                <Icon
                  :icon="lot.id === projectId && expanded ? 'ep:arrow-down' : 'ep:arrow-right'"
                />
                <b>P</b><span :title="lot.name">{{ lot.name }}</span>
              </button>
              <div v-if="lot.id === projectId && expanded" class="branches">
                <button
                  v-for="item in lanes"
                  :key="item.laneId"
                  :class="{ current: item === lane }"
                  @click="pick(item)"
                >
                  <i :class="{ online: item.online }"></i
                  ><span :title="item.name">{{ item.name }}</span>
                  <small>{{ item.direction === 'ENTRY' ? '入' : '出' }}</small>
                </button>
                <small v-if="!lanes.length">{{ emptyText }}</small>
              </div>
            </div>
          </div>
          <p v-if="!groups.length">{{ keyword ? '未找到匹配项目或车场' : emptyText }}</p>
        </div>
      </aside>
      <main>
        <div class="tools">
          <strong :title="project?.name">{{ project?.name || '车道监控' }}</strong>
          <em v-if="project?.code === 'MR-DEMO'">虚拟联调</em>
          <small>车道监控</small>
          <div class="pages" v-if="pages > 1">
            <button :disabled="page === 0" @click="turn(-1)">〈</button>{{ page + 1 }} / {{ pages
            }}<button :disabled="page + 1 === pages" @click="turn(1)">〉</button>
          </div>
          <div class="modes">
            <button v-if="zoom" class="current" @click="zoom = false">还原</button>
            <button
              v-for="n in sizes"
              :key="n"
              :class="{ current: size === n && !zoom }"
              @click="resize(n)"
            >
              <span
                class="matrix"
                :style="{ gridTemplateColumns: 'repeat(' + (n === 4 ? 2 : 4) + ',1fr)' }"
                ><i v-for="k in n" :key="k"></i></span
              >{{ n }}画面
            </button>
          </div>
        </div>
        <div v-if="lanes.length" class="wall" :class="'cells' + (zoom ? 1 : size)">
          <template v-for="(item, index) in shown" :key="item?.laneId ?? 'blank' + index">
            <article
              v-if="item && projectId"
              class="cell"
              tabindex="0"
              @keydown.enter.self="pick(item)"
              @keydown.space.self.prevent="pick(item)"
              :class="{ chosen: lane === item }"
              @click="pick(item)"
              @dblclick="zoom = !zoom"
            >
              <LaneVideo
                v-if="showVideo(item) && item.webrtcUrl"
                :url="item.webrtcUrl"
                :key="'video-' + item.deviceId + '-' + reloadKey"
              />
              <Snapshot
                v-else-if="canView"
                :key="String(item.ossUpdatedAt) + '-' + reloadKey"
                :project-id="projectId"
                :lane="item"
              />
              <span v-else>无抓拍查看权限</span>
              <div class="caption">
                <b :class="{ exit: item.direction === 'EXIT' }">{{
                  item.direction === 'ENTRY' ? '入' : '出'
                }}</b>
                <strong :title="item.name">{{ item.name }}</strong>
                <i :class="{ online: item.online }"></i
                >{{ !item.deviceId ? '未绑定' : item.online ? '在线' : '离线' }}
                <div v-if="canView" class="feed-switch" @dblclick.stop>
                  <button :aria-pressed="!showVideo(item)" @click.stop="setVideo(item, false)"
                    >图片</button
                  >
                  <button
                    :disabled="!item.webrtcUrl"
                    :title="item.webrtcUrl ? '播放实时视频' : '请先在设备管理中填写播放链接'"
                    :aria-pressed="showVideo(item)"
                    @click.stop="setVideo(item, true)"
                    >视频</button
                  >
                </div>
                <button
                  class="zoom-feed"
                  aria-label="放大或还原"
                  @dblclick.stop
                  @click.stop="toggleZoom(item)"
                >
                  <Icon icon="ep:full-screen" />
                </button>
              </div>
              <div class="strip"
                ><strong>{{ item.plateNo || '等待识别' }}</strong>
                <em v-if="item.direction === 'EXIT' && item.orderStatus === 'UNPAID'">待收 {{ yuan(item.dueCents) }}</em>
                <time>{{ eventTime(item.recognizedAt) }}</time>
                <LaneGateControls :province="spaces?.settings?.province"
                  @charge="showManualCharge"
                  @refresh="load"
                  :key="projectId + '-' + item.laneId + '-' + item.deviceId"
                  :lane="item"
                  :project-id="projectId"
                  :lot="project?.name || String(projectId)"
                />
              </div>
            </article>
            <div v-else class="blank">空闲画面 {{ page * size + index + 1 }}</div>
          </template>
        </div>
        <div v-else class="blank">{{ emptyText }}</div>
        <div class="bottom">
          <section v-if="lane && projectId" class="details">
            <div class="current-vehicle">
              <div><b>车牌：</b><strong>{{ lane.plateNo || '等待识别' }}</strong>
                <span v-if="canView && (lane.plateImageId || (lane.ossPlateId && lane.ossServiceId))" class="plate-crop">
                  <Snapshot :key="reloadKey" :project-id="projectId" :lane="lane" plate-only />
                </span>
              </div>
              <div><b>类型：</b>{{ vehicleTypes[lane.vehicleType || ''] || '—' }}</div>
              <div><b>车道：</b>{{ lane.name }}</div>
              <div><b>时间：</b>{{ logTime(lane.recognizedAt) }}</div>
              <div v-if="pendingCharges.length || canAct(lane)" class="quick-tools">
                <el-popover v-if="pendingCharges.length" v-model:visible="queueOpen" trigger="click"
                  placement="top" width="min(450px, 94vw)">
                  <template #reference>
                    <el-button type="primary" size="small" class="charge-count" :title="pendingChargeLabel">{{ pendingChargeLabel }}</el-button>
                  </template>
                  <h4>待收费队列 · {{ pendingCharges.length }} 个出口</h4>
                  <ChargeQueue :digits="spaces?.settings?.moneyDigits" :lanes="pendingCharges" @choose="chooseCharge" />
                </el-popover>
                <el-button v-if="canAct(lane) && canCapture" size="small" @click="prepare(lane, 'CAPTURE')">模拟抓拍</el-button>
                <el-button v-if="canAct(lane) && canOpen" size="small" @click="prepare(lane, 'OPEN_GATE')">模拟开闸</el-button>
              </div>
            </div>
          </section>
          <section v-if="canView" class="logs">
            <h3
              >实时通行记录 <small>最近 {{ records.length }} 条</small
              >
              <el-popover v-if="canOpen && pendingApprovals.length" trigger="click" placement="top" :width="310">
                <template #reference><button class="primary">待放行 {{ pendingApprovals.length }}</button></template>
                <div v-for="item in pendingApprovals" :key="item.passageId" class="pending-pass">
                  <span>{{ item.plateNo }} · {{ item.name }}</span>
                  <el-button link type="primary" :disabled="sending" @click="reopenApproval(item)">去处理</el-button>
                </div>
              </el-popover>
              <input
                v-model.trim="filter"
                type="search"
                placeholder="筛选车牌或车道"
                aria-label="筛选通行记录"
            />
              <PlateKeyboard v-model="filter" />
            </h3>
            <div class="scroll">
              <table>
                <thead>
                  <tr>
                    <th>车牌号</th><th>所属车场</th>
                    <th>入场时间</th><th>出场时间</th><th>状态</th>
                    <th v-if="canViewFees" title="本次停车应收总额">收费金额</th><th>图片</th><th>详情</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="row in filtered" :key="row.id">
                    <td>{{ isGate(row) ? '人工开闸' : row.plateNo || '—' }}</td>
                    <td><span class="log-name" :title="String(row.projectName || project?.name || '')">{{ row.projectName || project?.name || '—' }}</span></td>
                    <td>{{ logTime(isGate(row) && row.direction === 'ENTRY' ? row.occurredAt : row.entryAt) }}</td>
                    <td>{{ logTime(isGate(row) && row.direction === 'EXIT' ? row.occurredAt : row.exitAt) }}</td>
                    <td :class="{ entered: !row.exitAt }">{{ passageState(row) }}</td>
                    <td v-if="canViewFees">{{ row.payableCents == null ? '—' : yuan(Number(row.payableCents)) }}</td>
                    <td>
                      <el-popover v-if="pictures(row).length > 1" trigger="click" placement="top" :width="220">
                        <template #reference><button class="view-photo">查看</button></template>
                        <div v-for="picture in pictures(row)" :key="picture.label">
                          <el-button link type="primary" @click="preview(picture)">{{ picture.label }}</el-button>
                        </div>
                      </el-popover>
                      <button v-else class="view-photo" :disabled="!pictures(row).length"
                        @click="preview(pictures(row)[0])">查看</button>
                    </td>
                    <td><button type="button" class="view-photo" aria-label="查看通行详情"
                      @click="visitDetail = row">查看</button></td>
                  </tr>
                </tbody>
              </table>
              <p v-if="!filtered.length">暂无匹配的通行记录</p>
            </div>
          </section>
        </div>
      </main>
    </section>
  </Teleport>
  <ApprovalDialog v-if="approvalRequest" :current="approvalRequest" :queue="approvalQueue"
    :seconds="approvalLeft" :busy="sending" @choose="activeApproval = $event"
    @dismiss="dismissApproval" @confirm="confirmPassage" />
  <el-dialog v-if="charge && projectId" :model-value="true" append-to-body
    :title="'出口收费 · ' + charge.name" width="min(720px,96vw)" :close-on-click-modal="false"
    :close-on-press-escape="false" :show-close="false">
    <template #header>
      <div class="charge-head">
        <strong>出口收费<template v-if="pendingCharges.length > 1"> · {{ charge.name }}</template></strong>
        <span v-if="chargeLeft">{{ chargeLeft }} 秒后自动关闭</span>
        <span>{{ pendingChargeLabel }}</span>
        <el-button size="small" @click="minimizeCharges">收起</el-button>
      </div>
    </template>
    <ChargeQueue :digits="spaces?.settings?.moneyDigits" v-if="pendingCharges.length > 1" :lanes="pendingCharges"
      :current="charge.passageId" @choose="chooseCharge" />
    <ChargePanel :digits="spaces?.settings?.moneyDigits" :cancel-allowed="spaces?.settings?.cancelAllowed" ref="chargePanel" :key="charge.passageId" :lane="charge" :project-id="projectId" :records="records"
      :can-view="canView" :can-pay="canPay" :command="commandLabel[charge.commandStatus || '']"
      @pay="pay" @settled="settled" @discount="load" />
  </el-dialog>
  <el-image-viewer v-if="photo" :url-list="[photo]" teleported @close="clearPhoto" />
  <Dialog :model-value="!!visitDetail" title="实时通行详情" width="min(680px, 94vw)"
    @update:model-value="visitDetail = undefined">
    <el-descriptions v-if="visitDetail" border :column="2" style="overflow-wrap: anywhere">
      <template v-if="isGate(visitDetail)">
        <el-descriptions-item label="操作类型">人工开闸</el-descriptions-item>
        <el-descriptions-item label="操作人">{{ visitDetail.operatorName }}</el-descriptions-item>
        <el-descriptions-item label="操作时间">{{ logTime(visitDetail.occurredAt) }}</el-descriptions-item>
        <el-descriptions-item label="相机">{{ visitDetail.deviceName || '—' }}</el-descriptions-item>
      </template>
      <el-descriptions-item v-else label="车牌号">{{ visitDetail.plateNo }}</el-descriptions-item>
      <el-descriptions-item label="所属车场">{{ visitDetail.projectName || project?.name || '—' }}</el-descriptions-item>
      <el-descriptions-item label="所属车道" :span="2">{{ visitLane(visitDetail) }}</el-descriptions-item>
      <el-descriptions-item v-if="!isGate(visitDetail)" label="入场时间">{{ logTime(visitDetail.entryAt) }}</el-descriptions-item>
      <el-descriptions-item v-if="!isGate(visitDetail)" label="出场时间">{{ logTime(visitDetail.exitAt) }}</el-descriptions-item>
      <el-descriptions-item label="状态">{{ passageState(visitDetail) }}</el-descriptions-item>
      <el-descriptions-item v-if="canViewFees && !isGate(visitDetail)" label="收费金额">
        {{ visitDetail.payableCents == null ? '—' : yuan(Number(visitDetail.payableCents)) }}
      </el-descriptions-item>
      <el-descriptions-item v-for="[label, value] in (isGate(visitDetail) ? [] : passageSources(visitDetail))" :key="label" :label="label">
        {{ value }}
      </el-descriptions-item>
    </el-descriptions>
  </Dialog>
  <Dialog v-model="commandDialog" title="虚拟相机操作" width="480px">
    <el-form label-width="85px"
      ><el-form-item label="操作原因"><el-input v-model="reason" maxlength="120" /></el-form-item
    ></el-form>
    <template #footer>
      <el-button @click="commandDialog = false">取消</el-button>
      <el-button type="primary" :loading="sending" :disabled="!reason.trim()" @click="send"
        >发送模拟指令</el-button
      >
    </template>
  </Dialog>
</template>
<script setup lang="ts">
import { deskMoney } from '@/api/parking/settings'
import PlateKeyboard from '@/components/PlateInput/PlateKeyboard.vue'
import { useUserStore } from '@/store/modules/user' 
import request from '@/config/axios'
import { ossPicture } from '@/api/parking/oss'
import { approveGate, expirePopup } from '@/api/parking/laneGate'
import { projectOptions, ownerProjects, type OwnerProject } from '@/api/parking/catalog'
import type { CatalogItem } from '@/api/parking/catalog'
import { eventTime, sendDeviceCommand } from '@/api/parking/devices'
import { ledgerPage, mockPayment, mockPaymentEnabled } from '@/api/parking/ledger'
import type { LedgerRow } from '@/api/parking/ledger'
import { workbenchSnapshot } from '@/api/parking/operations'
import type { WorkbenchLane } from '@/api/parking/operations'
import { checkPermi } from '@/utils/permission'
import { passageSources } from '../components/passageSources'
import ChargePanel from './ChargePanel.vue'
import ApprovalDialog from './ApprovalDialog.vue'
import ChargeQueue from './ChargeQueue.vue'
import Snapshot from './Snapshot.vue'
import LaneGateControls from './LaneGateControls.vue'
import LaneVideo from './LaneVideo.vue'
import { useParkingRealtime } from '../components/useParkingRealtime'

defineOptions({ name: 'ParkingWorkbench' })
const userStore = useUserStore()
const accountName = computed(() => userStore.getUser.username || userStore.getUser.nickname || '—')
const router = useRouter()
const message = useMessage()
const projects = ref<CatalogItem[]>([])
const projectId = ref<number>()
const lanes = ref<WorkbenchLane[]>([])
const records = ref<LedgerRow[]>([])
const visitDetail = ref<LedgerRow>()
watch(projectId, () => { visitDetail.value = undefined })
onDeactivated(() => { visitDetail.value = undefined })
const canPay = ref(false)
const canOpen = computed(() => checkPermi(['parking:gate:open']))
const canCapture = computed(() => checkPermi(['parking:device:debug-send']))
const spaces = ref<import('@/api/parking/operations').WorkbenchSnapshot>()
const yuan = (amount?: number | null) => deskMoney(amount, spaces.value?.settings?.moneyDigits)
const project = computed(() => projects.value.find((item) => item.id === projectId.value))

const commandDialog = ref(false)
const deviceId = ref<number>()
const type = ref('')
const reason = ref('')
const sending = ref(false)
const commandLabel: Record<string, string> = {
  CREATED: '待发送',
  PUBLISHED: '已发布',
  ACKNOWLEDGED: '已接收',
  EXECUTED: '已有执行回执',
  FAILED: '失败',
  TIMEOUT: '超时',
  EXPIRED: '过期',
  CANCELLED: '已取消'
}
function logTime(value: LedgerRow[string]) {
  return typeof value === 'number' || (typeof value === 'string' && value) ? eventTime(value) : '—'
}
const canViewFees = computed(() => checkPermi(['parking:order:query']))
const isGate = (row: LedgerRow) => row.decision === 'MANUAL_OPEN'
function passageState(row: LedgerRow) {
  if (isGate(row)) return '开闸成功'
  const decision = row.exitAt ? row.exitDecision : row.decision
  const timeout = (row.exitAt ? row.exitTimeoutAt : row.popupTimeoutAt) ? ' · 弹窗超时' : ''
  if (decision === 'VEHICLE_ENTERED' && timeout) return '超时入场'
  if (decision === 'PAYMENT_REQUIRED') return '待收费' + timeout
  if (decision === 'MANUAL_REQUIRED') {
    if (timeout) return '弹窗超时'
    const current = pendingApprovals.value.some(item => row.exitAt
      ? item.passageId === row.exitPassageId
      : item.passageId === row.id)
    return current || !canOpen.value ? '待放行' : '已失效'
  }
  if (decision === 'RECOGNIZED_ONLY') return row.exitAt ? '出口识别' : '入口识别'
  return row.exitAt ? '已出场' : '已入场'
}
function hasPlate(row: LedgerRow) {
  const plate = String(row.plateNo ?? '').trim()
  return row.decision !== 'NO_PLATE' && !!plate && !/^(?:无牌车?|未识别|未识别车牌|未知|无车牌|NO_PLATE|UNKNOWN|null|[-—]+)$/i.test(plate)
}
function visitLane(row: LedgerRow) {
  if (row.direction === 'EXIT') return row.exitLaneName || row.laneName || '—'
  const entry = row.entryLaneName || row.laneName
  return [entry, row.exitLaneName].filter(Boolean).join(' → ') || '—'
}
function pictures(row: LedgerRow) {
  if (isGate(row)) return row.imageId || row.gatePicture
    ? [{ label: '开闸抓拍', id: row.imageId, oss: row.gatePicture, closeUp: false, gate: true }] : []
  return [
    { label: '入场全景', id: row.imageId, oss: row.ossFullId, closeUp: false },
    { label: '入场车牌特写', id: row.plateImageId, oss: row.ossPlateId, closeUp: true },
    { label: '出场全景', id: row.exitImageId, oss: row.exitOssFullId, closeUp: false },
    { label: '出场车牌特写', id: row.exitPlateImageId, oss: row.exitOssPlateId, closeUp: true }
  ].filter(item => (item.id || item.oss) && (row.direction !== 'EXIT' || item.label.startsWith('出场')))
}
const photo = ref('')
let previewId = 0
function clearPhoto() {
  previewId++
  if (photo.value) URL.revokeObjectURL(photo.value)
  photo.value = ''
}
async function preview(picture: ReturnType<typeof pictures>[number]) {
  const { id, oss, closeUp } = picture
  const lot = projectId.value
  if (!lot || (!id && !oss)) return
  clearPhoto()
  const current = previewId
  const blob = id
    ? await request.download<Blob>({ url: '/parking/image/get', params: { projectId: lot, id } })
    : 'gate' in picture
      ? await request.download<Blob>({ url: '/parking/oss/gate-picture', params: { projectId: lot, commandId: oss } })
      : await ossPicture(lot, Number(oss), closeUp)
  if (current !== previewId) return
  if (!blob.type.startsWith('image/')) return message.error('无法读取车辆图片')
  photo.value = URL.createObjectURL(blob)
}
watch(projectId, clearPhoto)
onBeforeUnmount(clearPhoto)
onDeactivated(clearPhoto)

const reloadKey = ref(0)
const active = ref(true)
const folded = ref(window.innerWidth < 900)
const expanded = ref(true)
const keyword = ref('')
const closed = reactive<Record<number, boolean>>({})
const owners = ref<OwnerProject[]>([])
const groups = computed(() => {
  const result = new Map<number, { id: number; name: string; lots: CatalogItem[] }>()
  for (const lot of projects.value) {
    const id = lot.ownerProjectId ?? 0
    const name = owners.value.find((o) => o.id === id)?.name || (id ? '项目 ' + id : '未分配项目')
    if (!(name + lot.name).toLowerCase().includes(keyword.value.toLowerCase())) continue
    if (!result.has(id)) result.set(id, { id, name, lots: [] })
    result.get(id)!.lots.push(lot)
  }
  return [...result.values()]
})
const canView = computed(() => checkPermi(['parking:passage:query']))
const imageMode = reactive(new Set<number>())
function showVideo(item: WorkbenchLane) {
  return Boolean(canView.value && item.webrtcUrl && !imageMode.has(item.laneId))
}
function setVideo(item: WorkbenchLane, live: boolean) {
  pick(item)
  if (live) imageMode.delete(item.laneId)
  else imageMode.add(item.laneId)
}
const filter = ref('')
const filtered = computed(() =>
  records.value.filter((r) =>
    [r.plateNo, visitLane(r), ...(isGate(r) ? [r.operatorName, '人工开闸'] : [])].some((v) =>
      String(v ?? '')
        .toUpperCase()
        .includes(filter.value.toUpperCase())
    )
  )
)
const sizes = [4, 8, 16]
const saved = Number(localStorage.getItem('parking.wall.size'))
const size = ref(sizes.includes(saved) ? saved : 4)
const zoom = ref(false)
const selected = ref<number>()
const vehicleTypes: Record<string,string> = { MONTHLY:'月租车', TEMPORARY:'临时车', FREE:'免费车', VIP:'贵宾车', BLACKLIST:'黑名单' }
const dismissed = reactive(new Set<number>())
const pendingCharges = computed(() => lanes.value.filter(l => canViewFees.value && l.direction === 'EXIT' && l.chargePending
  && l.passageId && l.deviceId && l.orderId && l.orderStatus === 'UNPAID' && Number(l.dueCents) >= 0))
const pendingChargeLabel = computed(() => {
  const items = pendingCharges.value
  return items.length === 1 ? '待收费 1 · ' + items[0].name : '待收费 ' + items.length
})
const queueOpen = ref(false)
const activeCharge = ref<number>()
const manualChargeLane = ref<number>()
function chooseCharge(item: WorkbenchLane) {
  queueOpen.value = false
  dismissed.delete(item.passageId!)
  activeCharge.value = item.passageId
  selected.value = item.laneId
}
function minimizeCharges() {
  for (const item of pendingCharges.value) dismissed.add(item.passageId!)
  activeCharge.value = undefined
}
function showManualCharge(laneId: number) {
  manualChargeLane.value = laneId
  void load()
}
watch(pendingCharges, items => {
  const requested = items.find(l => l.laneId === manualChargeLane.value)
  if (requested) {
    manualChargeLane.value = undefined
    chooseCharge(requested)
  }
  if (!items.some(l => l.passageId === activeCharge.value))
    activeCharge.value = items.find(l => !l.popupTimeoutAt && !dismissed.has(l.passageId!))?.passageId
  if (!items.length) queueOpen.value = false
})
const charge = computed(() => active.value && canViewFees.value
  ? pendingCharges.value.find(l => l.passageId === activeCharge.value && !dismissed.has(l.passageId!))
  : undefined)
const dismissedApprovals = reactive(new Map<number, number>())
const activeApproval = ref<number>()
const expiredApprovals = reactive(new Map<number, number>())
const pendingApprovals = computed(() => active.value && canOpen.value
  ? lanes.value.filter(item => item.approvalPending && !item.popupTimeoutAt && item.passageId
    && item.plateNo && expiredApprovals.get(item.laneId) !== item.passageId)
    .sort((a, b) => a.passageId! - b.passageId!)
  : [])
const approvalQueue = computed(() => pendingApprovals.value.filter(item =>
  dismissedApprovals.get(item.laneId) !== item.passageId))
const approvalRequest = computed(() =>
  approvalQueue.value.find(item => item.passageId === activeApproval.value) ?? approvalQueue.value[0])
// Keep each recognition's original deadline across polling and operator selection.
const approvalDeadlines = new Map<number, number>()
const approvalLeft = ref(0)
watch(pendingApprovals, (items, _, cleanup) => {
  const project = projectId.value
  const now = Date.now()
  for (const [id, deadline] of approvalDeadlines) {
    if (deadline < now - 25000) approvalDeadlines.delete(id)
  }
  for (const item of items) {
    const id = item.passageId!
    const remaining = 25000 - Number(item.recognitionAgeMs || 0)
    const duration = item.direction === 'ENTRY'
      ? Math.min(item.popupSeconds || 25, 25) * 1000 - Number(item.recognitionAgeMs || 0)
      : item.popupSeconds ? Math.min(item.popupSeconds * 1000, remaining) : remaining
    approvalDeadlines.set(id, Math.min(approvalDeadlines.get(id) ?? Infinity, now + duration))
  }
  if (!items.length || !project) return
  const tick = () => {
    const time = Date.now()
    for (const item of items) {
      const id = item.passageId!
      if (time < approvalDeadlines.get(id)! || sending.value || project !== projectId.value) continue
      if (!pendingApprovals.value.some(l => l.passageId === id)) continue
      expiredApprovals.set(item.laneId, id)
      if (item.direction === 'ENTRY') {
        void refreshRecords()
      } else if (item.popupSeconds) {
        void expirePopup(project, id).then(() => load()).catch(() => message.error('弹窗已关闭，超时记录写回失败'))
      }
    }
    const id = approvalRequest.value?.passageId
    approvalLeft.value = id ? Math.max(0, Math.ceil(((approvalDeadlines.get(id) ?? time) - time) / 1000)) : 0
  }
  const interval = setInterval(tick, 200)
  cleanup(() => clearInterval(interval))
  tick()
}, { immediate: true })
const chargePanel = ref<InstanceType<typeof ChargePanel>>()
function popupCountdown(current: () => WorkbenchLane | undefined) {
  const left = ref(0)
  // Polling replaces lane objects. Restart only when the displayed passage changes.
  watch(() => current()?.passageId, (id, _, cleanup) => {
    left.value = 0
    const lane = current()
    const project = projectId.value
    if (!lane?.popupSeconds || !id || !project) return
    const duration = lane.popupSeconds * 1000
    const deadline = Date.now() + Math.max(0, duration)
    const tick = () => {
      left.value = Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
      if (left.value || chargePanel.value?.busy) return
      clearInterval(timer)
      if (current()?.passageId !== id || projectId.value !== project) return
      settled(id)
      if (!lane.popupTimeoutAt) {
        void expirePopup(project, id).then(() => load()).catch(() => message.error('弹窗已关闭，超时记录写回失败'))
      }
    }
    const timer = setInterval(tick, 200)
    cleanup(() => clearInterval(timer))
    tick()
  }, { immediate: true })
  return left
}
const chargeLeft = popupCountdown(() => charge.value)

function dismissApproval(item: WorkbenchLane) {
  if (item.passageId) dismissedApprovals.set(item.laneId, item.passageId)
}
async function confirmPassage(item: WorkbenchLane) {
  if (!projectId.value || !item.passageId || sending.value) return
  if (!isCurrentApproval(item)) return
  sending.value = true
  try {
    await approveGate(projectId.value, item.passageId)
    expiredApprovals.set(item.laneId, item.passageId)
    message.success(item.plateNo + (item.direction === 'ENTRY' ? ' 已提交入场放行' : ' 已提交出场放行'))
  } finally {
    sending.value = false
    await load()
  }
}
function settled(id: number) {
  dismissed.add(id)
  if (activeCharge.value === id)
    activeCharge.value = pendingCharges.value.find(l => !l.popupTimeoutAt && !dismissed.has(l.passageId!))?.passageId
  void load()
}
watch(projectId, () => {
  dismissed.clear()
  activeCharge.value = manualChargeLane.value = undefined
  queueOpen.value = false
})
const lane = computed(() => lanes.value.find((l) => l.laneId === selected.value) ?? lanes.value[0])
const page = computed(() => Math.floor(Math.max(0, lanes.value.indexOf(lane.value)) / size.value))
const pages = computed(() => Math.ceil(lanes.value.length / size.value))
const shown = computed(() =>
  zoom.value && lane.value
    ? [lane.value]
    : Array.from({ length: size.value }, (_, i) => lanes.value[page.value * size.value + i])
)
function toggleZoom(item: WorkbenchLane) {
  pick(item)
  zoom.value = !zoom.value
}
function pick(item: WorkbenchLane) {
  selected.value = item.laneId
  if (window.innerWidth < 900) folded.value = true
}
function turn(delta: number) {
  pick(lanes.value[(page.value + delta) * size.value])
  zoom.value = false
}
function resize(n: number) {
  size.value = n
  zoom.value = false
  localStorage.setItem('parking.wall.size', String(n))
}
async function fullscreen() {
  try {
    if (document.fullscreenElement) await document.exitFullscreen()
    else await document.documentElement.requestFullscreen()
  } catch {
    message.warning('浏览器未允许全屏')
  }
}
const clock = ref(new Date().toLocaleString())
const timer = window.setInterval(() => (clock.value = new Date().toLocaleString()), 1000)
const emptyText = ref('正在加载…')
let sequence = 0
function timestamp(value: LedgerRow[string]) {
  if (typeof value === 'number') return value
  if (typeof value !== 'string') return 0
  return Date.parse(/(?:Z|[+-]\d\d:\d\d)$/.test(value) ? value : value.replace(' ', 'T') + 'Z') || 0
}
async function load() {
  const id = projectId.value
  if (!id || !active.value) return
  const seq = ++sequence
  const requestedAt = Date.now()
  const [channels, log, gates] = await Promise.allSettled([
    workbenchSnapshot(id),
    canView.value
      ? ledgerPage('passage/workbench', { projectId: id, pageNo: 1, pageSize: 30 })
      : Promise.resolve({ list: [] as LedgerRow[] }),
    canView.value
      ? ledgerPage('manual-gate/page', { projectId: id, pageNo: 1, pageSize: 30, successfulOnly: true })
      : Promise.resolve({ list: [] as LedgerRow[] })
  ])
  if (seq !== sequence || id !== projectId.value) return
  const latest = lanes.value.reduce((max, l) => Math.max(max, Number(l.passageId || 0)), 0)
  // Include request time so the client does not offer a stale gate command during a slow refresh.
  const latency = Date.now() - requestedAt
  spaces.value = channels.status === 'fulfilled'
    ? channels.value
    : undefined
  lanes.value = channels.status === 'fulfilled' ? channels.value.lanes.map(lane => ({
    ...lane, recognitionAgeMs: Number(lane.recognitionAgeMs || 0) + latency
  })) : []
  const newest = lanes.value.reduce<WorkbenchLane | undefined>((item, l) =>
    Number(l.passageId || 0) > Number(item?.passageId || 0) ? l : item, undefined)
  if (!zoom.value && newest?.passageId && Number(newest.passageId) > latest) selected.value = newest.laneId
  if (log.status === 'fulfilled' || gates.status === 'fulfilled') {
    const visits = log.status === 'fulfilled' ? log.value.list.filter(hasPlate) : records.value.filter(r => !isGate(r))
    const opens: LedgerRow[] = gates.status === 'fulfilled'
      ? gates.value.list.map(r => ({ ...r, id: -r.id }))
      : records.value.filter(isGate)
    // Preserve ingestion order within visits, even for backdated manual entries.
    const merged: LedgerRow[] = []
    let i = 0
    for (const visit of visits) {
      while (i < opens.length && timestamp(opens[i].occurredAt) >= timestamp(visit.exitAt || visit.occurredAt))
        merged.push(opens[i++])
      merged.push(visit)
    }
    records.value = merged.concat(opens.slice(i)).slice(0, 30)
  }
  emptyText.value = channels.status === 'fulfilled' ? '暂无启用车道' : '车道加载失败，请刷新'
  selected.value = lane.value?.laneId
}
function selectLot(id: number) {
  if (id === projectId.value) {
    expanded.value = !expanded.value
    return
  }
  expanded.value = true
  zoom.value = false
  selected.value = undefined
  filter.value = ''
  lanes.value = []
  records.value = []
  emptyText.value = '正在加载…'
  spaces.value = undefined
  projectId.value = id
  return load()
}
let initSeq = 0
async function init() {
  reloadKey.value++
  const token = ++initSeq
  const [lots, names] = await Promise.all([projectOptions(), ownerProjects().catch(() => [])])
  if (token !== initSeq) return
  projects.value = lots
  owners.value = names
  if (!lots.length) {
    spaces.value = undefined
    projectId.value = undefined
    lanes.value = []
    records.value = []
    emptyText.value = '暂无可访问车场'
  } else if (project.value) await load()
  else await selectLot(lots[0].id)
}
onMounted(() => {
  void init()
  if (checkPermi(['parking:payment:mock']))
    void mockPaymentEnabled().then((v) => (canPay.value = v))
})
onActivated(() => {
  if (!active.value) {
    active.value = true
    void init()
  }
})
onDeactivated(() => {
  active.value = false
  commandDialog.value = false
  sequence++
})
onBeforeUnmount(() => window.clearInterval(timer))

function canAct(lane: WorkbenchLane) {
  return lane.brand === 'SIMULATOR' && lane.online && lane.deviceId
}

function prepare(lane: WorkbenchLane, action: string) {
  deviceId.value = lane.deviceId
  type.value = action
  reason.value = ''
  commandDialog.value = true
}

async function send() {
  if (!deviceId.value || !reason.value.trim()) return
  sending.value = true
  try {
    await sendDeviceCommand({
      deviceId: deviceId.value,
      type: type.value,
      reason: reason.value.trim()
    })
    commandDialog.value = false
    message.success('模拟指令已登记，请查看执行回执')
    await load()
  } finally {
    sending.value = false
  }
}

function isCurrentApproval(item: WorkbenchLane) {
  if (item.passageId && pendingApprovals.value.some(l => l.passageId === item.passageId)
      && (approvalDeadlines.get(item.passageId) ?? 0) > Date.now()) return true
  message.warning('当前识别已失效，正在刷新待放行车辆')
  void load()
  return false
}
function reopenApproval(item: WorkbenchLane) {
  if (sending.value || !isCurrentApproval(item)) return
  activeApproval.value = item.passageId
  dismissedApprovals.delete(item.laneId)
}

async function pay(lane: WorkbenchLane) {
  const id = projectId.value
  const order = lane.orderId
  const amount = lane.dueCents
  if (!id || !order || !amount) return
  try {
    await message.confirm('确认登记模拟付款 ' + yuan(amount) + '？', '仅模拟环境')
  } catch {
    return
  }
  await mockPayment({
    projectId: id,
    orderId: order,
    amountCents: amount,
    transactionNo: crypto.randomUUID()
  })
  message.success('模拟付款已登记')
  await load()
}

// Coalesce bursts without continually invalidating a slower request.
let refreshing = false
let queued = false
async function refreshRecords() {
  if (refreshing) {
    queued = true
    return
  }
  refreshing = true
  try {
    do {
      queued = false
      await load()
    } while (queued && active.value)
  } finally {
    refreshing = false
  }
}
useParkingRealtime(projectId, refreshRecords)
</script>
<style scoped src="./desk.css"></style>

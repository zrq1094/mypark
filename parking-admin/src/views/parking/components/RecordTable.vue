<template>
  <section ref="ledgerRoot" style="min-width: 0">
    <header class="ledger-heading">
      <h1>{{ title || setup.title }}</h1>
      <div v-if="isVisitList" class="ledger-actions">
        <ManualEntry v-if="kind === 'inpark' && projectId && checkPermi(['parking:session:create'])"
          :key="projectId" :project-id="projectId" :project-name="projects.find(p => p.id === projectId)?.name"
          @saved="resetPassages" />
      <el-button v-if="visitExportPermission && checkPermi([visitExportPermission])" type="success" plain
        :disabled="!projectId || loading || !total" :loading="exporting" @click="exportPassages"
        :title="'按上次查询条件导出全部页的' + setup.title">
        <Icon icon="ep:download" class="mr-5px" />导出 Excel
      </el-button>
      </div>
      <div v-if="canWrite" class="ledger-actions">
        <MonthlyImport v-if="kind === 'monthly'" :key="projectId" :project-id="projectId"
          :project-name="projects.find(p => p.id === projectId)?.name" @saved="resetMonthly" />
        <el-button v-if="kind === 'monthly'" type="success" plain :disabled="!projectId" :loading="exporting"
          title="导出当前停车场中符合筛选条件的全部月租" @click="exportMonthly">
          <Icon icon="ep:download" class="mr-5px" />导出 Excel
        </el-button>
        <MonthlyWhitelist v-if="canManageList" :key="'list-' + projectId" :project-id="projectId"
          :rows="selectedMonthly" />
        <el-button type="primary" :disabled="!projectId" @click="edit()">
          <Icon icon="ep:plus" class="mr-5px" /> {{ kind === 'rules' ? '新增规则版本' : kind === 'monthly' ? '新增月租' : '新增车辆' }}
        </el-button>
      </div>
    </header>
    <ContentWrap>
      <el-form inline @submit.prevent="search">
        <el-form-item label="项目">
          <ProjectSelect v-model="projectId" :projects="projects" placeholder="选择停车场" class="w-210px" @change="search" />
        </el-form-item>
        <template v-if="kind === 'payments'">
          <el-form-item label="收款方式">
            <el-select v-model="paymentMethod" class="w-140px" clearable placeholder="全部方式" @change="search">
              <el-option v-for="(label, code) in receiptMethods" :key="code" :value="code" :label="label" />
            </el-select>
          </el-form-item>
          <el-form-item label="收费类型">
            <el-select v-model="chargeType" class="w-140px" clearable placeholder="全部类型" @change="search">
              <el-option v-for="(label, code) in chargeTypes" :key="code" :value="code" :label="label" />
            </el-select>
          </el-form-item>
        </template>
        <el-form-item v-if="setup.plate" :label="kind === 'payments' ? '车牌号' : '车牌'">
          <PlateInput v-model="plate" clearable maxlength="24" placeholder="请输入车牌" />
        </el-form-item>
        <el-form-item v-if="kind === 'payments'" label="付款时间">
          <el-date-picker v-model="paymentRange" type="datetimerange" :default-time="defaultTime"
            start-placeholder="付款开始时间" end-placeholder="付款结束时间" range-separator="至" @change="search" />
        </el-form-item>
        <el-form-item v-if="kind === 'passage'" label="订单状态">
          <el-select v-model="orderStatus" clearable placeholder="全部状态" class="w-145px">
            <el-option v-for="(label, value) in passageStatuses" :key="value" :label="label" :value="value" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="kind === 'passage'" label="仅看实时">
          <el-switch v-model="realtimeOnly" aria-label="仅看实时记录，排除历史补传" @change="search" />
        </el-form-item>
        <template v-if="isVisitList">
          <el-form-item label="入场时间">
            <el-date-picker v-model="entryRange" type="datetimerange" :default-time="defaultTime"
              start-placeholder="入场开始时间" end-placeholder="入场结束时间" range-separator="至" />
          </el-form-item>
          <el-form-item v-if="kind === 'passage'" label="出场时间">
            <el-date-picker v-model="exitRange" type="datetimerange" :default-time="defaultTime"
              start-placeholder="出场开始时间" end-placeholder="出场结束时间" range-separator="至" />
          </el-form-item>
        </template>
        <template v-if="kind === 'recognition' || kind === 'manualGate'">
          <el-form-item :label="kind === 'manualGate' ? '关键词' : '相机'">
            <el-input v-model.trim="camera" clearable maxlength="128" :placeholder="kind === 'manualGate' ? '操作人、车道或相机' : '名称或序列号'"  class="w-180px" />
          </el-form-item>
          <el-form-item label="方向">
            <el-select v-model="direction" clearable placeholder="全部方向" class="w-125px">
              <el-option label="入口" value="ENTRY" /><el-option label="出口" value="EXIT" />
            </el-select>
          </el-form-item>
          <el-form-item :label="kind === 'manualGate' ? '操作时间' : '识别时间'" >
            <el-date-picker v-model="recognitionRange" type="datetimerange" :default-time="defaultTime"
              start-placeholder="开始时间" end-placeholder="结束时间" range-separator="至" />
          </el-form-item>
        </template>
        <template v-if="kind === 'monthly'">
          <el-form-item label="车主姓名">
            <el-input v-model.trim="ownerName" clearable maxlength="64" placeholder="车主姓名或编号" class="w-170px" />
          </el-form-item>
          <el-form-item label="手机号码">
            <el-input v-model.trim="mobile" clearable maxlength="24" placeholder="请输入手机号码" class="w-180px" />
          </el-form-item>
          <el-form-item label="到期时间">
            <el-date-picker v-model="expiryRange" type="datetimerange" value-format="YYYY-MM-DD HH:mm:ss"
              :default-time="defaultTime" start-placeholder="起始时间" end-placeholder="截止时间" range-separator="至" />
          </el-form-item>
          <el-form-item label="到期状态">
            <el-select v-model="expiryStatus" clearable placeholder="全部状态" class="w-190px" @change="search">
              <el-option label="正常" value="NORMAL" />
              <el-option label="即将到期（30 天内）" value="EXPIRING" />
              <el-option label="已过期" value="EXPIRED" />
            </el-select>
          </el-form-item>
        </template>
        <el-form-item>
          <el-button native-type="submit" type="primary">查询</el-button>
          <el-button v-if="kind === 'payments'" @click="resetPayments">重置</el-button>
          <el-button v-if="isVisitList" @click="resetPassages">重置</el-button>
          <el-popover v-if="hasDetails" trigger="click" placement="bottom-end" :width="310">
            <template #reference><el-button plain>列设置</el-button></template>
            <el-checkbox-group v-model="selectedKeys" class="ledger-options" :min="1">
              <el-checkbox v-for="[key, label] in setup.columns" :key="key" :value="key">{{ label }}</el-checkbox>
            </el-checkbox-group>
            <el-button link type="primary" @click="customKeys = undefined">恢复默认</el-button>
          </el-popover>
          <el-button v-if="kind === 'recognition' || kind === 'manualGate'" @click="resetRecognition">重置</el-button>
          <el-button v-if="kind === 'monthly'" @click="resetMonthly">重置</el-button>
        </el-form-item>
      </el-form>
      <el-table @selection-change="setMonthlySelection" class="parking-ledger" border v-loading="loading" :data="items" row-key="id" :empty-text="kind === 'monthly' ? '暂无符合条件的月租车辆' : '当前项目暂无记录'">
        <el-table-column v-if="canManageList" type="selection" fixed="left" width="44" />
        <el-table-column v-for="column in visibleColumns" :key="column[0]" :label="column[1]"
          :fixed="(kind === 'passage' || kind === 'monthly') && column[0] === 'plateNo' ? 'left' : false"
          :min-width="columnWidth(column[0])" show-overflow-tooltip>
          <template #default="{ row }">
            <el-tag v-if="column[0] === 'recognitionStatus'" size="small" :type="row.recognitionStatus === 'RECOGNIZED' ? 'success' : row.recognitionStatus === 'NO_PLATE' ? 'info' : 'warning'">
              {{ recognitionLabels[row.recognitionStatus] || '识别异常' }}
            </el-tag>
            <el-tag v-else-if="column[0] === 'brand' && row.brand === 'SIMULATOR'" type="warning">模拟相机</el-tag>
            <span v-else-if="kind === 'passage' && ['status', 'duration'].includes(column[0])" :class="{ 'passage-dot': column[0] === 'duration' ? row.entryAt && row.exitAt : row[column[0]], 'duration-dot': column[0] === 'duration' }">{{ compactValue(column[0], row) }}</span>
            <el-tag size="small" v-else-if="(column[0] === 'status' || column[0] === 'expiryStatus') && row[column[0]]" :type="statusColor(String(row[column[0]]))">{{ render(column[0], row) }}</el-tag>
            <span v-else :title="String(render(column[0], row))" :class="{ 'money-cell': column[0].endsWith('Cents') }">{{ compactValue(column[0], row) }}</span>
          </template>
        </el-table-column>
        <el-table-column v-if="kind === 'passage' || kind === 'recognition' || kind === 'manualGate' || kind === 'inpark'" label="图片" :width="kind === 'inpark' ? 88 : 60" align="center" fixed="right">
          <template #default="{ row }">
            <el-popover v-if="row.exitImageId || row.exitPlateImageId || row.exitOssFullId || row.exitOssPlateId || ((row.imageId || row.ossFullId) && (row.plateImageId || row.ossPlateId))" trigger="click" placement="left" :width="200">
              <template #reference>
                <el-button size="small" plain type="primary" aria-label="查看车辆图片">{{ isVisitList ? '查看' : '浏览' }}</el-button>
              </template>
              <div v-if="row.imageId || row.plateImageId || row.ossFullId || row.ossPlateId">
                <span v-if="kind !== 'recognition'">入场 </span>
                <el-button v-if="row.imageId || row.ossFullId" link type="primary" @click="preview(row, false)">全景</el-button>
                <el-button v-if="row.plateImageId || row.ossPlateId" link type="primary" @click="preview(row, true)">车牌特写</el-button>
              </div>
              <div v-if="row.exitImageId || row.exitPlateImageId || row.exitOssFullId || row.exitOssPlateId">
                出场
                <el-button v-if="row.exitImageId || row.exitOssFullId" link type="primary" @click="preview(row, false, true)">全景</el-button>
                <el-button v-if="row.exitPlateImageId || row.exitOssPlateId" link type="primary" @click="preview(row, true, true)">车牌特写</el-button>
              </div>
            </el-popover>
            <el-button v-else-if="row.gatePicture || row.imageId || row.plateImageId || row.ossFullId || row.ossPlateId" size="small" plain type="primary"
              aria-label="查看车辆图片" @click="preview(row, !row.imageId && !row.ossFullId)">{{ isVisitList ? '查看' : '浏览' }}</el-button>
            <el-tooltip v-else-if="isVisitList" content="暂无可查看的抓拍图片" placement="top">
              <span><el-button size="small" plain disabled aria-label="暂无可查看的抓拍图片">查看</el-button></span>
            </el-tooltip>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column v-if="hasDetails" label="详情" width="46" fixed="right" align="center">
          <template #default="{ row }"><el-button link type="primary" @click="detail = row">查看</el-button></template>
        </el-table-column>
        <el-table-column v-if="(kind === 'orders' && canPay) || (canWrite && vehicleViews.includes(kind))"
          label="操作" :width="kind === 'monthly' ? 132 : 84" fixed="right">
          <template #default="{ row }">
            <el-button v-if="kind === 'orders' && row.status === 'UNPAID'" link type="primary" @click="pay(row)">模拟付款</el-button>
            <el-button v-else-if="vehicleViews.includes(kind)" link type="primary" @click="edit(row)">编辑</el-button>
            <el-button v-if="kind === 'monthly'" link type="success" :disabled="!row.enabled" @click="renewal?.open(row)">续费</el-button>
            <el-button v-if="kind === 'monthly'" link type="danger" @click="removeMonthly(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <Pagination v-model:page="pageNo" v-model:limit="pageSize" :total="total" @pagination="load" />
    </ContentWrap>

    <Dialog :model-value="!!detail" :title="setup.title + '详情'" width="min(720px, 94vw)" @update:model-value="detail = undefined">
      <el-descriptions v-if="detail" border :column="2" class="ledger-detail">
        <el-descriptions-item v-for="[key, label] in setup.columns" :key="key" :label="label">
          {{ key === 'recognitionStatus' ? recognitionLabels[String(detail[key])] || '识别异常' : render(key, detail) }}
        </el-descriptions-item>
        <template v-if="kind === 'passage'">
          <el-descriptions-item v-for="[label, value] in passageSources(detail)" :key="label" :label="label">
            {{ value }}
          </el-descriptions-item>
        </template>
      </el-descriptions>
    </Dialog>
    <el-image-viewer v-if="photo" :url-list="[photo]" teleported @close="clearPhoto" />
    <MonthlyRenewal v-if="kind === 'monthly' && canWrite && projectId" :key="'renew-' + projectId"
      ref="renewal" :project-id="projectId" @saved="load" />
    <MonthlyDialog v-if="kind === 'monthly' && canWrite && projectId" :key="projectId" ref="monthlyDialog"
      :project-id="projectId" @saved="search" />
    <Dialog v-else v-model="visible" :title="kind === 'rules' ? '新增计费规则版本' : draft.id ? '编辑资料' : '新增资料'" :width="kind === 'rules' ? '780px' : '580px'">
      <el-form :label-width="kind === 'rules' ? '152px' : '116px'">
        <template v-if="kind === 'rules'">
          <el-form-item label="规则名称"><el-input v-model="draft.name" maxlength="100" placeholder="同名规则将新增版本" /></el-form-item>
          <el-form-item label="生效时间"><el-date-picker v-model="draft.effectiveAt" type="datetime" /></el-form-item>
          <el-form-item label="计费模式">
            <el-radio-group v-model="draft.billingMode">
              <el-radio-button value="DAY24">每日周期（1440分钟）</el-radio-button>
              <el-radio-button value="PERIODS">多时段</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="免费时长（分钟）"><el-input-number v-model="draft.freeMinutes" :min="0" :max="1440" :precision="0" /></el-form-item>
          <el-form-item label="扣除免费时长"><el-switch v-model="draft.deductFree" /></el-form-item>
          <template v-if="draft.billingMode === 'DAY24'">
          <el-form-item label="计费周期">从计费起点起，每 1440 分钟重新计算首段费用和封顶金额。不足 60 分钟按 60 分钟计。</el-form-item>
          <el-form-item label="首60分钟（元）"><el-input-number v-model="draft.firstYuan" :min="0" :max="1000000" :precision="2" :step="0.01" /></el-form-item>
          <el-form-item label="每续60分钟（元）"><el-input-number v-model="draft.laterYuan" :min="0" :max="1000000" :precision="2" :step="0.01" /></el-form-item>
          <el-form-item label="周期封顶（元）"><el-input-number v-model="draft.capYuan" :min="0" :max="1000000" :precision="2" :step="0.01" /><span class="ml-10px">0 表示无封顶</span></el-form-item>
          </template>
          <template v-else>
            <p>按停车场当地时间从早到晚填写。每段独立计费，最后一段延续到次日第一段开始。</p>
            <div class="rate-grid">
              <b>开始时间</b><b>结束时间</b><b>首60分钟（元）</b><b>每续60分钟（元）</b><b>封顶（元）</b>
              <span></span>
              <template v-for="(rate, i) in draft.rates" :key="i">
                <el-input v-model="rate.start" type="time" />
                <span>{{ i === draft.rates.length - 1 ? '次日 ' : '' }}{{ draft.rates[(i + 1) % draft.rates.length].start }}</span>
                <el-input-number v-for="field in rateFields" :key="field" v-model="rate[field]"
                  :min="0" :max="1000000" :precision="2" :step="0.01" :controls="false" style="width:100%" />
                <el-button link type="danger" :disabled="draft.rates.length <= 2" @click="draft.rates.splice(i, 1)">删除</el-button>
              </template>
            </div>
            <el-button link type="primary" :disabled="draft.rates.length >= 24" @click="draft.rates.push(newRate(''))">＋ 添加时段</el-button>
            <p>封顶填 0 表示不限额。免费时长整次仅享受一次，各段不足 60 分钟按 60 分钟计。</p>
          </template>
          <el-form-item label="离场宽限（分钟）"><el-input-number v-model="draft.graceMinutes" :min="0" :max="1440" :precision="0" /></el-form-item>
        </template>
        <template v-else>
          <el-form-item label="车牌"><PlateInput v-model="draft.plateNo" maxlength="24" :disabled="!!draft.id" /></el-form-item>
          <el-form-item label="车辆类型">
            <el-select v-model="draft.vehicleType">
              <el-option v-for="type in customTypes" :key="type.id"
                :label="type.name + '（' + type.typeCode + '）'" :value="'type:' + type.id" />
              <el-option v-for="(label, value) in legacyTypes" :key="value" :label="label" :value="value" />
            </el-select>
          </el-form-item>
          <el-form-item label="启用"><el-switch v-model="draft.enabled" /></el-form-item>
          <el-form-item label="备注"><el-input v-model="draft.remark" maxlength="240" /></el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </Dialog>
  </section>
</template>

<script setup lang="ts">
import { warnDebt } from '@/api/parking/settings'
import PlateInput from '@/components/PlateInput/index.vue'
import { minutes, toCents } from '@/api/parking/ledger'
import { getVehicleTypes, type VehicleType } from '@/api/parking/vehicleType'
import dayjs from 'dayjs'
import { useElementSize } from '@vueuse/core'
import request from '@/config/axios'
import download from '@/utils/download'
import { projectOptions } from '@/api/parking/catalog'
import type { CatalogItem } from '@/api/parking/catalog'
import { eventTime } from '@/api/parking/devices'
import { paymentMethods, ledgerPage, mockPayment, mockPaymentEnabled, saveParkingData, yuan } from '@/api/parking/ledger'
import type { LedgerRow } from '@/api/parking/ledger'
import { checkPermi } from '@/utils/permission'
import MonthlyWhitelist from './MonthlyWhitelist.vue'
import { passageSources } from './passageSources'
import ManualEntry from './ManualEntry.vue'
import MonthlyImport from './MonthlyImport.vue'
import { terms } from '@/api/parking/monthlyRate'
import MonthlyRenewal from './MonthlyRenewal.vue'
import MonthlyDialog from './MonthlyDialog.vue'
import ProjectSelect from './ProjectSelect.vue'
import { useParkingRealtime } from './useParkingRealtime'

type Kind = 'manualGate' | 'recognition' | 'monthly' | 'free' | 'blacklist' | 'inpark' | 'passage' | 'exceptions' | 'rules' | 'orders' | 'payments'
const props = defineProps<{ kind: Kind; title?: string }>()
const passageColumns = [
  ['plateNo','车牌号'], ['plateColor','车牌类型'], ['vehicleType','车辆类型'], ['status','订单状态'],
  ['projectName','车场名称'], ['areaName','停车区域'], ['entryAt','入场时间'], ['entryLaneName','入口车道'],
  ['exitAt','出场时间'], ['exitLaneName','出口车道'], ['duration','停车时长'],
  ...(checkPermi(['parking:order:query']) ? [['payableCents','应收金额'], ['paidCents','实收金额'], ['paymentStatus','付款状态']] : []),
  ['freeReason','免费原因'], ['occurredAt','记录时间'],
  ['direction','方向'], ['laneName','通道'], ['deviceName','相机'], ['historical','补传']
]
const views: Record<Kind, { title: string; endpoint: string; plate: boolean; columns: string[][] }> = {
  monthly: { title: '月租车辆', endpoint: 'vehicle/monthly/page', plate: true, columns: [
    ['plateNo','车牌号'],['ownerNo','车主编号'],['expiryStatus','到期状态'],['endsAt','到期时间'],['vehicleType','车辆类型'],['packageMonths','收费套餐'],['spaceNo','车位号'],['spaceName','车位名称'],['spaceCount','车位数'],
    ['ownerName','车主姓名'],['mobile','手机号码'],['startsAt','开始时间'],
    ['dueCents','应付金额'],['paidCents','支付金额'],['address','车主住址'],['remark','备注'],['enabled','启用']
  ] },
  free: { title: '免费车辆', endpoint: 'vehicle/free/page', plate: true, columns: [['plateNo','车牌'],['vehicleType','车辆类型'],['enabled','启用'],['remark','备注']] },
  blacklist: { title: '黑名单', endpoint: 'vehicle/blacklist/page', plate: true, columns: [['plateNo','车牌'],['enabled','启用'],['remark','原因']] },
  inpark: { title: '在场车辆', endpoint: 'session/in-park', plate: true, columns: [
    ['plateNo','车牌号'], ['plateColor','车牌类型'], ['vehicleType','车辆类型'],
    ['projectName','车场名称'], ['areaName','停车区域'], ['entryAt','入场时间']
  ] },
  manualGate: { title: '人工开闸记录', endpoint: 'manual-gate/page', plate: false, columns: [
    ['occurredAt','操作时间'],['laneName','车道'],['direction','方向'],['operatorName','操作人'],
    ['gateStatus','开闸结果'],['repliedAt','回执时间'],['deviceName','相机名称'],['reason','操作原因']
  ] },
  recognition: { title: '识别记录', endpoint: 'recognition/page', plate: true, columns: [
    ['occurredAt','识别时间'],['plateNo','车牌号'],['recognitionStatus','识别结果'],['vehicleType','车辆类型'],['decision','放行判断'],['gateStatus','开闸指令'],['direction','方向'],
    ['laneName','通道'],['deviceName','相机名称'],['deviceSn','序列号'],['brand','设备品牌'],
    ['historical','补传'],['receivedAt','接收时间']
  ] },
  passage: { title: '进出记录', endpoint: 'passage/visits', plate: true, columns: passageColumns },
  exceptions: { title: '异常记录', endpoint: 'exception/page', plate: true, columns: [['occurredAt','记录时间'],['plateNo','车牌'],['reason','异常原因'],['status','状态']] },
  rules: { title: '收费规则', endpoint: 'billing/rule/page', plate: false, columns: [['id','规则版本 ID'],['versionNumber','版本'],['effectiveAt','生效时间'],['freeSeconds','免费时长（分钟）'],['billingMode','计费模式'],['rateJson','费率（元，首60分钟 / 每续60分钟 / 封顶）'],['graceSeconds','离场宽限（分钟）']] },
  orders: { title: '收费订单', endpoint: 'order/page', plate: true, columns: [['id','订单号'],['plateNo','车牌'],['status','付款状态'],['originalCents','原价'],['dueCents','待收'],['paidCents','已收'],['ruleVersion','规则版本'],['createdAt','创建时间']] },
  payments: { title: '收费流水', endpoint: 'payment/page', plate: true, columns: [['transactionNo','交易编号'],['orderId','订单号'],['plateNo','车牌号'],['paymentMethod','收款方式'],['chargeType','收费类型'],['amountCents','金额'],['status','状态'],['paidAt','付款时间']] }
}
const vehicleViews: Kind[] = ['free','blacklist','monthly']
const vehicleTypes = { TEMPORARY: '临时车', MONTHLY: '月租车', FREE: '免费车', VIP: '贵宾车', BLACKLIST: '黑名单' }
const labels: Record<string, string> = {
  NORMAL:'正常', EXPIRING:'即将到期', EXPIRED:'已过期',
  ...vehicleTypes, IN_PARK:'在场', LANE_DENIED:'禁止通行', MANUAL_REQUIRED:'待手动放行', MANUAL_APPROVED:'已手动确认', PENDING_ENTRY:'待入场', PENDING_EXIT:'待离场', EXITED:'已离场',
  UNPAID:'待付款', PAID:'已付款', SUCCESS:'成功', OPEN:'待处理', ENTRY:'入口', EXIT:'出口',
  INNER_ENTERED:'进入内场', INNER_EXITED:'离开内场', VEHICLE_ENTERED:'确认入场', VEHICLE_EXITED:'确认离场', PAYMENT_REQUIRED:'等待付款', CHARGE_CANCELLED:'已取消收费', CANCELLED:'已取消',
  INNER_ACTIVE: '车辆尚未离开内场', DUPLICATE_ENTRY:'重复入场', NO_ENTRY:'无入场记录', NO_RECENT_EXIT:'范围内无出场记录', HISTORY_ONLY:'历史补传', PARK_FULL:'车位已满',
  RECOGNIZED_ONLY:'仅识别', NO_PLATE:'无牌车', IMAGE_INVALID:'识别成功，图片异常',
  NO_FEE_RULE:'未配置计费规则', PROJECT_DISABLED:'车场已停用', INVALID_TIME:'识别时间异常',
  GATE_UNAVAILABLE:'道闸不可用', UNEXPECTED_PASSAGE:'通行待核查'
}
const setup = computed(() => views[props.kind])
const isVisitList = computed(() => props.kind === 'passage' || props.kind === 'inpark')
const visitExportPermission = computed(() => props.kind === 'inpark' ? 'parking:session:export'
  : props.kind === 'passage' ? 'parking:passage:export' : '')
const realtimeOnly = ref(false)
const detail = ref<LedgerRow>()

const ledgerRoot = ref<HTMLElement>()
const { width: ledgerWidth } = useElementSize(ledgerRoot)
const hasDetails = computed(() => ['monthly','passage','recognition','manualGate','orders','rules'].includes(props.kind))
// Keep the primary columns in their original order. Additional event metadata is selectable.
const supplementary: Partial<Record<Kind, string[]>> = {
  passage: ['paymentStatus', 'occurredAt', 'direction', 'laneName', 'deviceName', 'historical'],
  monthly: ['address', 'remark']
}
function defaultKeys() {
  const extra = supplementary[props.kind] ?? []
  return setup.value.columns.map(([key]) => key).filter(key => !extra.includes(key))
}
const customKeys = ref<string[]>()
watch(() => props.kind, () => { customKeys.value = undefined })
const selectedKeys = computed({
  get() {
    if (customKeys.value) return customKeys.value
    const keys = defaultKeys()
    const optional: Partial<Record<Kind, string[]>> = {
      passage: ['freeReason', 'plateColor', 'vehicleType'],
      monthly: ['spaceName', 'startsAt', 'spaceCount', 'enabled', 'packageMonths'],
      recognition: ['receivedAt', 'deviceSn', 'brand']
    }
    const actions = props.kind === 'monthly' ? (canManageList.value ? 222 : canWrite.value ? 178 : 46) : 106
    let required = keys.reduce((total, key) => total + columnWidth(key), actions)
    for (const key of optional[props.kind] ?? []) {
      if (!ledgerWidth.value || required <= ledgerWidth.value - 44) break
      keys.splice(keys.indexOf(key), 1)
      required -= columnWidth(key)
    }
    return keys
  },
  set(value: string[]) { customKeys.value = value }
})
const visibleColumns = computed(() => setup.value.columns.filter(([key]) => selectedKeys.value.includes(key)))
const widths: Record<string, number> = {
  paymentMethod: 94, chargeType: 94, amountCents: 98,
  plateNo: 78, plateColor: 62, vehicleType: 66, status: 66, decision: 74, duration: 104,
  projectName: 130, areaName: 88, entryLaneName: 70, exitLaneName: 70, deviceName: 88, deviceSn: 100,
  recognitionStatus: 78, gateStatus: 78, direction: 46, historical: 44, expiryStatus: 84,
  spaceNo: 60, spaceName: 70, spaceCount: 52, ownerNo: 96, ownerName: 68, mobile: 94, enabled: 42,
  id: 88, versionNumber: 54, billingMode: 164, freeSeconds: 120, rateJson: 270, graceSeconds: 120, transactionNo: 190, remark: 132
}
const shortTime = computed(() => props.kind !== 'inpark' && ledgerWidth.value > 0 && ledgerWidth.value < 1240)
const narrowVisitWidths: Record<string, number> = {
  projectName: 100, areaName: 68, entryLaneName: 60, exitLaneName: 60,
  status: 60, payableCents: 60, paidCents: 60
}
function columnWidth(key: string) {
  if (props.kind === 'payments' && key === 'plateNo') return 120
  if (props.kind === 'passage' && ledgerWidth.value < 1120 && narrowVisitWidths[key]) return narrowVisitWidths[key]
  if (key.endsWith('At')) return shortTime.value ? 100 : 136
  return widths[key] ?? 66
}
function compactValue(key: string, row: LedgerRow) {
  if (key.endsWith('At') && row[key] != null) {
    const date = dayjs(timestamp(row[key]))
    if (date.isValid()) return date.format(shortTime.value ? 'MM-DD HH:mm:ss' : 'YYYY-MM-DD HH:mm:ss')
  }

  return render(key, row)
}

function timestamp(value: LedgerRow[string]) {
  if (typeof value === 'number') return value
  if (typeof value !== 'string' || !value) return NaN
  return Date.parse(/(?:Z|[+-]\d\d:\d\d)$/.test(value) ? value : value.replace(' ', 'T') + 'Z')
}

function parkingDuration(row: LedgerRow) {
  if (!row.entryAt || !row.exitAt) return '—'
  const elapsed = timestamp(row.exitAt) - timestamp(row.entryAt)
  if (!Number.isFinite(elapsed) || elapsed < 0) return '—'
  const totalMinutes = Math.floor(elapsed / 60000)
  const hours = Math.floor(totalMinutes / 60)
  const remainder = totalMinutes % 60
  if (!hours) return remainder + '分钟'
  return hours + '小时' + (remainder ? remainder + '分钟' : '')
}
const message = useMessage()
const projects = ref<CatalogItem[]>([])
const projectId = ref<number>()
const items = ref<LedgerRow[]>([])
const selectedMonthly = ref<LedgerRow[]>([])
const canManageList = computed(() => props.kind === 'monthly' && canWrite.value &&
  checkPermi(['parking:device:query']) && checkPermi(['parking:device:update']))
function setMonthlySelection(rows: LedgerRow[]) {
  selectedMonthly.value = rows
}
const total = ref(0)
const pageNo = ref(1)
const pageSize = ref(10)
const receiptMethods: Record<string, string> = { ...paymentMethods, MOCK: '模拟支付' }
const chargeTypes: Record<string, string> = { TEMPORARY: '临时停车', MONTHLY_RENEWAL: '月租续费' }
const paymentMethod = ref<string>()
const chargeType = ref<string>()
const plate = ref('')
const paymentRange = ref<[Date, Date] | null>(null)
function paymentFilters() {
  return {
    paymentMethod: paymentMethod.value || undefined, chargeType: chargeType.value || undefined,
    plate: plate.value.trim() || undefined,
    fromMs: paymentRange.value?.[0].getTime(), toMs: paymentRange.value?.[1].getTime()
  }
}
let paymentQuery = paymentFilters()
function resetPayments() {
  paymentMethod.value = chargeType.value = undefined
  paymentRange.value = null
  plate.value = ''
  return search()
}
const passageStatuses = { IN_PARK: '已入场', EXITED: '已出场' }
const orderStatus = ref<string>()
const entryRange = ref<[Date, Date] | null>(null)
const exitRange = ref<[Date, Date] | null>(null)
function passageFilters() {
  return {
    plate: plate.value.trim() || undefined,
    entryFromMs: entryRange.value?.[0].getTime(), entryToMs: entryRange.value?.[1].getTime(),
    ...(props.kind === 'passage' ? {
      orderStatus: orderStatus.value || undefined,
      exitFromMs: exitRange.value?.[0].getTime(), exitToMs: exitRange.value?.[1].getTime(),
      realtimeOnly: realtimeOnly.value
    } : {})
  }
}
let passageQuery = passageFilters()
function resetPassages() {
  plate.value = ''
  entryRange.value = exitRange.value = null
  orderStatus.value = undefined
  realtimeOnly.value = false
  return search()
}

const ownerName = ref('')
const mobile = ref('')
const expiryRange = ref<string[] | null>(null)
const expiryStatus = ref<string>()
const defaultTime = [new Date(2000, 0, 1), new Date(2000, 0, 1, 23, 59, 59)]
function monthlyFilters() {
  return {
    plate: plate.value.trim() || undefined, ownerName: ownerName.value || undefined, mobile: mobile.value || undefined,
    expiresFrom: expiryRange.value?.[0], expiresTo: expiryRange.value?.[1], expiryStatus: expiryStatus.value || undefined
  }
}
const recognitionLabels: Record<string, string> = {
  RECOGNIZED: '已识别', NO_PLATE: '无牌车', VERIFY_FAILED: '加密验证失败', LANE_MISMATCH: '方向不符',
  INVALID_PLATE: '车牌异常', INVALID_EVENT_TIME: '时间异常', INVALID_RESULT_TYPE: '上报类型异常'
}
const camera = ref('')
const direction = ref<string>()
const recognitionRange = ref<[Date, Date] | null>(null)
function recognitionFilters() {
  return { plate: plate.value.trim() || undefined, camera: camera.value || undefined, direction: direction.value || undefined,
    fromMs: recognitionRange.value?.[0].getTime(), toMs: recognitionRange.value?.[1].getTime() }
}
let recognitionQuery = recognitionFilters()
function resetRecognition() {
  camera.value = plate.value = ''
  direction.value = undefined
  recognitionRange.value = null
  return search()
}
let applied = monthlyFilters()
const loading = ref(false)
const visible = ref(false)
const saving = ref(false)
const canPay = ref(false)
const canWrite = computed(() => props.kind === 'rules'
  ? checkPermi(['parking:billing:write'])
  : vehicleViews.includes(props.kind) && checkPermi(['parking:vehicle:write']))
const rateFields = ['firstYuan', 'laterYuan', 'capYuan'] as const
const newRate = (start: string) => ({ start, firstYuan: 5, laterYuan: 3, capYuan: 30 })
function rateInCents(rate: Pick<ReturnType<typeof newRate>, typeof rateFields[number]>) {
  return { firstHourCents: toCents(rate.firstYuan), laterHourCents: toCents(rate.laterYuan), maxCents: toCents(rate.capYuan) }
}
const draft = reactive({
  billingMode: 'DAY24', rates: [newRate('08:00'), newRate('20:00')],
  id: undefined as number | undefined, plateNo: '', vehicleType: 'TEMPORARY', enabled: true, remark: '',
  effectiveAt: new Date(),
  name: '', freeMinutes: 15, deductFree: false, firstYuan: 5, laterYuan: 3, capYuan: 30, graceMinutes: 15
})
import { ossPicture } from '@/api/parking/oss'
const photo = ref('')
let previewId = 0
function clearPhoto() {
  previewId++
  if (photo.value) URL.revokeObjectURL(photo.value)
  photo.value = ''
}
async function preview(row: LedgerRow, closeUp: boolean, exit = false) {
  const id = exit ? (closeUp ? row.exitPlateImageId : row.exitImageId) : (closeUp ? row.plateImageId : row.imageId)
  clearPhoto()
  const current = previewId
  const ossId = exit ? (closeUp ? row.exitOssPlateId : row.exitOssFullId) : (closeUp ? row.ossPlateId : row.ossFullId)
  const blob = row.gatePicture ? await request.download<Blob>({
    url: '/parking/oss/gate-picture', params: { projectId: row.projectId, commandId: row.gatePicture }
  }) : !id && ossId ? await ossPicture(Number(row.projectId),Number(ossId),closeUp) : await request.download<Blob>({
    url: '/parking/image/get',
    params: { projectId: row.projectId, id }
  })
  if (current !== previewId) return
  if (!blob.type.startsWith('image/')) return message.error('无法读取车辆图片')
  photo.value = URL.createObjectURL(blob)
}
watch(projectId, () => {
  clearPhoto()
  detail.value = undefined
})
onBeforeUnmount(clearPhoto)
onDeactivated(clearPhoto)
let stamp = 0

function render(key: string, row: LedgerRow) {
  if (key === 'projectName') return row.projectName || projects.value.find(item => item.id === row.projectId)?.name || '—'
  if (key === 'duration') return parkingDuration(row)
  if (key === 'plateColor') {
    const color = String(row.plateColor ?? '').trim()
    const colors: Record<string, string> = { BLUE:'蓝牌车', GREEN:'绿牌车', YELLOW:'黄牌车', WHITE:'白牌车', BLACK:'黑牌车' }
    return colors[color.toUpperCase()] || (color && color !== 'null' ? color : '—')
  }
  if (key === 'freeReason') {
    if (row.releaseMethod === 'WAIVE') return '免费放行'
    if (row.status !== 'EXITED' || Number(row.payableCents) > 0) return '—'
    return row.sessionType === 'FREE' ? '免费车' : row.sessionType === 'MONTHLY' ? '月租车' : '—'
  }
  if (props.kind === 'passage' && key === 'status') return row.exitAt ? '已出场' : '已入场'
  if (props.kind === 'manualGate' && key === 'gateStatus' && row.gateStatus === 'EXECUTED') return '开闸成功'
  if (key === 'gateStatus') return ({
    CREATED: '待发送', PUBLISHED: '等待回执', EXECUTED: '相机已应答', FAILED: '执行失败',
    CANCELLED: '已取消', EXPIRED: '指令过期', TIMEOUT: '应答超时'
  } as Record<string, string>)[String(row[key])] ?? '—'
  if (props.kind === 'recognition' && ['brand', 'laneName', 'deviceName', 'deviceSn', 'plateNo'].includes(key)) {
    if (key === 'brand') return ({ SIMULATOR: '模拟相机', HX: '华夏', GENERIC: '通用 MQTT', VZ: '臻识', QY: '芊熠' } as Record<string,string>)[String(row.brand)] || row.brand
    return row[key] || '—'
  }
  if (key === 'vehicleType' && row.promotedAt) return '月租车（已补位）'
  if (key === 'vehicleType' && row.monthlyOverflow) return '临时车（月租超额）'
  if (key === 'vehicleType' && row.typeName) return row.typeName
  if (key === 'packageMonths' && row[key] != null && Number(row[key]) === 0) return '自定义'
  if (key === 'packageMonths') return terms.find(t => t.months === Number(row[key]))?.label ?? '待选套餐'
  if (key === 'billingMode') return row.billingMode === 'PERIODS' ? '多时段' : row.billingMode === 'DAY24' ? '每日周期（1440分钟）' : '历史单次'
  if (key === 'rateJson') {
    const rates: { start: string; firstHourCents: number; laterHourCents: number; maxCents: number }[] = row.rateJson ? JSON.parse(String(row.rateJson)) : [{ start: '', firstHourCents: Number(row.firstHourCents), laterHourCents: Number(row.laterHourCents), maxCents: Number(row.maxCents) }]
    return rates.map((r, i) => (r.start ? r.start + '–' + rates[(i + 1) % rates.length].start + ' ' : '') +
      [yuan(r.firstHourCents), yuan(r.laterHourCents), r.maxCents ? yuan(r.maxCents) : '不限'].join(' / ')).join('；')
  }
  const value = row[key]
  if (key === 'paymentMethod') return receiptMethods[String(value)] ?? (value || '未记录')
  if (key === 'chargeType') return chargeTypes[String(value)] ?? '—'
  if (value == null || value === '') return '—'
  if (key.endsWith('At')) return eventTime(value as string | number)
  if (key === 'freeSeconds' || key === 'graceSeconds') return minutes(Number(value))
  if (key.endsWith('Cents')) return yuan(Number(value))
  if (key === 'enabled' || key === 'historical') return value ? '是' : '否'
  return labels[String(value)] ?? value
}

function statusColor(status: string) {
  if (status === 'EXPIRED') return 'danger'
  if (['NORMAL','PAID','SUCCESS','IN_PARK','EXITED'].includes(status)) return 'success'
  if (['EXPIRING','UNPAID','OPEN','PENDING_EXIT'].includes(status)) return 'warning'
  return 'info'
}

async function load() {
  const current = ++stamp
  if (!projectId.value) {
    items.value = []
    total.value = 0
    loading.value = false
    return
  }
  loading.value = !items.value.length
  try {
    const page = await ledgerPage(setup.value.endpoint, {
      projectId: projectId.value, pageNo: pageNo.value, pageSize: pageSize.value,
      ...(props.kind === 'payments' ? paymentQuery :
        isVisitList.value ? passageQuery : ['recognition','manualGate'].includes(props.kind) ? recognitionQuery : props.kind === 'monthly' ? applied : { plate: plate.value || undefined })
    })
    if (current === stamp) {
      items.value = page.list
      total.value = page.total
    }
  } finally {
    if (current === stamp) loading.value = false
  }
}

const exporting = ref(false)
async function exportPassages() {
  const project = projectId.value
  if (!project || exporting.value || !total.value) return
  const name = projects.value.find(p => p.id === project)?.name || String(project)
  exporting.value = true
  try {
    const file = await request.download<Blob>({
      url: props.kind === 'inpark' ? '/parking/session/in-park/export' : '/parking/passage/export',
      params: { projectId: project, ...passageQuery }, timeout: 120000
    })
    if (!file?.size) return message.warning('没有符合查询条件的' + setup.value.title)
    download.file(file, setup.value.title + '-' + name + '-' + dayjs().format('YYYYMMDD-HHmmss') + '.xlsx',
      'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')
  } finally {
    exporting.value = false
  }
}

async function exportMonthly() {
  const project = projectId.value
  if (!project || exporting.value) return
  const name = projects.value.find(p => p.id === project)?.name || String(project)
  exporting.value = true
  try {
    const file = await request.download<Blob>({
      url: '/parking/vehicle/monthly/export', params: { projectId: project, ...monthlyFilters() },
      timeout: 90000
    })
    if (!file?.size) return message.warning('没有符合条件的月租车辆')
    download.file(file, '月租车辆-' + name + '-' + Date.now() + '.xlsx',
      'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')
  } finally {
    exporting.value = false
  }
}

function resetMonthly() {
  ownerName.value = ''
  mobile.value = ''
  expiryStatus.value = undefined
  expiryRange.value = null
  plate.value = ''
  return search()
}

function search() {
  if (props.kind === 'payments') paymentQuery = paymentFilters()
  if (isVisitList.value) passageQuery = passageFilters()
  if (['recognition','manualGate'].includes(props.kind)) recognitionQuery = recognitionFilters()
  if (props.kind === 'monthly') applied = monthlyFilters()
  pageNo.value = 1
  items.value = []
  total.value = 0
  return load()
}

const renewal = ref<InstanceType<typeof MonthlyRenewal>>()
const monthlyDialog = ref<InstanceType<typeof MonthlyDialog>>()
async function removeMonthly(row: LedgerRow) {
  const project = projectId.value
  if (!project || project !== row.projectId) return
  try {
    await message.confirm('确定删除 ' + row.plateNo + ' 的月租吗？该记录下所有车牌将失去本次月租权益。')
  } catch { return }
  await request.delete({ url: '/parking/vehicle/monthly/delete', params: { projectId: project, id: row.id } })
  message.success('月租已删除')
  if (project === projectId.value) {
    if (items.value.length === 1 && pageNo.value > 1) pageNo.value--
    await load()
  }
}

const customTypes = ref<VehicleType[]>([])
const legacyTypes = computed(() => Object.fromEntries(Object.entries(vehicleTypes).filter(([key]) =>
  (props.kind === 'blacklist' ? key === 'BLACKLIST' : ['FREE','VIP'].includes(key)) &&
  ((draft.id && draft.vehicleType === key) || !customTypes.value.some(item => item.category === key)))))

async function edit(row?: LedgerRow) {
  if (props.kind === 'monthly') return monthlyDialog.value?.open(row)
  if (vehicleViews.includes(props.kind)) {
    customTypes.value = (await getVehicleTypes()).items.filter(t => props.kind === 'free' && t.category === 'FREE')
  }
  Object.assign(draft, {
    id: row?.id, plateNo: String(row?.plateNo ?? ''),
    vehicleType: row?.vehicleTypeId ? 'type:' + row.vehicleTypeId : String(row?.vehicleType ?? (props.kind === 'free' ? 'FREE' : props.kind === 'blacklist' ? 'BLACKLIST' : 'TEMPORARY')),
    enabled: Boolean(row?.enabled ?? true), remark: String(row?.remark ?? '')
  })
  if (!row && vehicleViews.includes(props.kind)) {
    const type = customTypes.value.find(item => item.category === draft.vehicleType && item.name === vehicleTypes[draft.vehicleType as keyof typeof vehicleTypes])
      ?? customTypes.value.find(item => item.category === draft.vehicleType)
    if (type) draft.vehicleType = 'type:' + type.id
  }
  visible.value = true
}

async function submit() {
  if (!projectId.value) return
  if (props.kind === 'rules' && (!draft.name.trim() || !draft.effectiveAt)) return message.warning('请填写规则名称及生效时间')
  if (props.kind === 'rules') {
    if (draft.freeMinutes == null || draft.graceMinutes == null) return message.warning('请填写免费时长和离场宽限')
    if (draft.billingMode === 'DAY24' && rateFields.some(field => draft[field] == null)) return message.warning('请填写收费金额')
  }
  if (props.kind === 'rules' && draft.billingMode === 'PERIODS') {
    if (draft.rates.some((r, i) => !r.start || (i > 0 && draft.rates[i - 1].start >= r.start)))
      return message.warning('请按从早到晚的顺序填写起始时间，不能重复')
    if (draft.rates.some(r => rateFields.some(field => r[field] == null))) return message.warning('请填写各时段金额')
  }
  if (props.kind !== 'rules' && !draft.plateNo.trim()) return message.warning('请输入车牌')
  saving.value = true
  try {
    const type = customTypes.value.find(item => 'type:' + item.id === draft.vehicleType)
    const payload = { ...draft, projectId: projectId.value,
      vehicleTypeId: type?.id, vehicleType: type?.category ?? draft.vehicleType }
    if (props.kind !== 'rules' && projectId.value) await warnDebt(projectId.value, [payload.plateNo.trim().toUpperCase()])
    if (props.kind === 'rules') await saveParkingData('billing/rule/create', {
      projectId: projectId.value, name: draft.name, effectiveAt: draft.effectiveAt, billingMode: draft.billingMode,
      freeSeconds: draft.freeMinutes * 60, graceSeconds: draft.graceMinutes * 60, deductFree: draft.deductFree,
      ...(draft.billingMode === 'PERIODS'
        ? { firstHourCents: 0, laterHourCents: 0, maxCents: 0,
            rates: draft.rates.map(rate => ({ start: rate.start, ...rateInCents(rate) })) }
        : rateInCents(draft))
    })
    else await saveParkingData(draft.id ? 'vehicle/listed/update' : 'vehicle/listed/create', payload, Boolean(draft.id))
    visible.value = false
    message.success('保存成功')
    await load()
  } finally {
    saving.value = false
  }
}

async function pay(row: LedgerRow) {
  if (!projectId.value) return
  const project = projectId.value
  const amount = Number(row.dueCents)
  try { await message.confirm('确认登记模拟付款 ' + yuan(amount) + '？', '仅模拟环境') } catch { return }
  const receipt = await mockPayment({ projectId: project, orderId: row.id, amountCents: amount, transactionNo: crypto.randomUUID() })
  message.success(receipt.commandId ? '模拟付款已登记，已生成虚拟开闸指令' : '模拟付款已登记')
  await load()
}

if (['passage', 'recognition', 'manualGate', 'inpark'].includes(props.kind)) useParkingRealtime(projectId, load)
onMounted(async () => {
  projects.value = await projectOptions()
  projectId.value = projects.value.find((project) => project.code === 'MR-DEMO')?.id ?? projects.value[0]?.id
  if (props.kind === 'orders' && checkPermi(['parking:payment:mock'])) canPay.value = await mockPaymentEnabled()
  await load()
})
</script>

<style scoped>
.parking-ledger { --el-table-header-bg-color: var(--el-fill-color); --el-table-header-text-color: var(--el-text-color-primary); font-size: 12px; }
.parking-ledger :deep(.cell) { padding-inline: 5px; line-height: 22px; white-space: nowrap; }
.parking-ledger :deep(.el-table__cell) { padding-block: 7px; }
.parking-ledger :deep(.el-button + .el-button) { margin-left: 4px; }
.parking-ledger :deep(.el-button) { font-size: 12px; }
.ledger-options { display: grid; grid-template-columns: 1fr 1fr; }
.ledger-options :deep(.el-checkbox) { margin-right: 0; }
.passage-dot::before { content: ''; display: inline-block; width: 6px; height: 6px; border-radius: 50%; background: var(--el-text-color-regular); margin-right: 4px; vertical-align: 2px; }
.duration-dot::before { background: var(--el-color-warning); }
.ledger-detail { overflow-wrap: anywhere; }
.ledger-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.ledger-actions :deep(.el-button + .el-button) { margin-left: 0; }
.ledger-heading { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 12px; margin: 6px 0 18px; }
h1 { font-size: 25px; margin: 0; }
.money-cell { color: var(--el-text-color-regular); font-variant-numeric: tabular-nums; }
.rate-grid { display: grid; grid-template-columns: 120px 90px repeat(3, minmax(105px, 1fr)) 45px; gap: 10px; align-items: center; overflow-x: auto; }
</style>

<template>
  <el-button type="primary" :loading="loading" @click="open">
    <Icon icon="ep:plus" class="mr-5px" />新增入场
  </el-button>
  <el-dialog v-model="visible" title="新增入场" width="min(490px, 95vw)" append-to-body
    :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <el-form label-width="92px" :disabled="saving" @submit.prevent>
      <el-form-item label="停车场">{{ projectName || projectId }}</el-form-item>
      <el-form-item label="车牌号" required>
        <PlateInput v-model="plate" placeholder="请输入完整车牌号" maxlength="24" clearable />
      </el-form-item>
      <el-form-item label="入场时间" required>
        <el-date-picker v-model="entryAt" type="datetime" placeholder="选择实际入场时间"
          :disabled-date="futureDate" style="width: 100%" />
      </el-form-item>
      <el-form-item label="停车区域" required>
        <el-select v-model="areaId" placeholder="请选择停车区域" @change="laneId = undefined">
          <el-option v-for="area in areas" :key="area.areaId" :value="area.areaId" :label="area.areaName" />
        </el-select>
      </el-form-item>
      <el-form-item label="入口车道">
        <el-select v-model="laneId" clearable :disabled="!lanes.length"
          :placeholder="lanes.length ? '选填，未知可留空' : '该区域暂无入口车道'">
          <el-option v-for="lane in lanes" :key="lane.laneId" :value="lane.laneId" :label="lane.laneName" />
        </el-select>
      </el-form-item>
      <el-form-item label="备注">
        <el-input v-model="remark" type="textarea" :rows="2" maxlength="120" show-word-limit placeholder="选填，如漏识别原因" />
      </el-form-item>
      <el-alert type="info" :closable="false" show-icon
        title="按实际入场时间匹配车辆类型和计费规则。补录不会开闸或播报。" />
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!plate.trim() || !entryAt || !areaId"
        @click="save">确认入场</el-button>
    </template>
  </el-dialog>
</template>
<script setup lang="ts">
import PlateInput from '@/components/PlateInput/index.vue'
import request from '@/config/axios'
import { ElMessage } from 'element-plus'

type Option = { areaId: number; areaName: string; laneId?: number; laneName?: string }
const props = defineProps<{ projectId: number; projectName?: string }>()
const emit = defineEmits(['saved'])
const url = '/parking/session/manual-entry'
const visible = ref(false)
const loading = ref(false)
const saving = ref(false)
const plate = ref('')
const remark = ref('')
const entryAt = ref<Date | null>(null)
const areaId = ref<number>()
const laneId = ref<number>()
const options = ref<Option[]>([])
const areas = computed(() => [...new Map(options.value.map(item => [item.areaId, item])).values()])
const lanes = computed(() => options.value.filter((item): item is Option & { laneId: number } =>
  item.areaId === areaId.value && !!item.laneId))
const futureDate = (date: Date) => date.getTime() > Date.now()

async function open() {
  if (loading.value) return
  loading.value = true
  try {
    options.value = await request.get<Option[]>({ url: url + '/options', params: { projectId: props.projectId } })
    if (!areas.value.length) return ElMessage.warning('请先为当前车场设置停车区域')
    areaId.value = areas.value.length === 1 ? areas.value[0].areaId : undefined
    laneId.value = undefined
    plate.value = remark.value = ''
    entryAt.value = new Date()
    visible.value = true
  } finally {
    loading.value = false
  }
}

async function save() {
  if (saving.value || !entryAt.value || !areaId.value) return
  const plateNo = plate.value.trim().toUpperCase()
  if (!/^[\p{L}\p{N}-]{2,24}$/u.test(plateNo)) return ElMessage.warning('请输入有效车牌号')
  if (futureDate(entryAt.value)) return ElMessage.warning('入场时间不能晚于当前时间')
  saving.value = true
  try {
    await request.post({ url, data: { projectId: props.projectId, areaId: areaId.value, laneId: laneId.value || null,
      plateNo, entryAt: entryAt.value.getTime(), remark: remark.value.trim() } })
    visible.value = false
    ElMessage.success(plateNo + ' 已加入在场车辆')
    emit('saved')
  } finally {
    saving.value = false
  }
}
</script>

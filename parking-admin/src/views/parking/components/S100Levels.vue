<template>
  <section class="levels" v-loading="loading">
    <p v-if="loading" class="hint">正在读取亮度和音量设置…</p>
    <p v-else-if="failed">未能读取上次下发值。<el-button link type="primary" @click="load">重新读取</el-button></p>
    <template v-else>
      <p class="hint">优先回填上次下发值，首次显示示例值。实际效果以控制卡为准。</p>
      <el-form label-width="100px" :disabled="!editable || busy || loading">
        <div class="section-title">
          <strong>显示设置</strong>
          <el-button type="primary" plain size="small" :disabled="disabled || !validLight" @click="apply(true)">下发亮度</el-button>
        </div>
        <el-form-item label="显示亮度">
          <el-slider v-model="brightness" :min="10" :max="100" show-input :show-input-controls="false" aria-label="显示亮度" />
          <span>%</span>
        </el-form-item>
        <div class="section-title">
          <strong>音量设置</strong>
          <el-button type="primary" plain size="small" :disabled="disabled || !validVolume" @click="apply(false)">下发音量</el-button>
        </div>
        <div class="volume-grid">
          <div>
            <el-form-item label="播报音量">
              <el-slider v-model="speech" show-input :show-input-controls="false" aria-label="播报音量" /><span>%</span>
            </el-form-item>
            <el-form-item label="广告视频音量">
              <el-slider v-model="video" show-input :show-input-controls="false" aria-label="广告视频音量" /><span>%</span>
            </el-form-item>
          </div>
          <div>
            <el-form-item label="分时音量">
              <el-radio-group v-model="mode">
                <el-radio-button value="keep">保持原设置</el-radio-button>
                <el-radio-button value="on">开启</el-radio-button>
                <el-radio-button value="off">关闭</el-radio-button>
              </el-radio-group>
            </el-form-item>
            <template v-if="mode === 'on'">
              <el-form-item label="生效时段">
                <input type="time" v-model="start" aria-label="开始时间" :disabled="!editable || busy" />
                <span>至</span>
                <input type="time" v-model="end" aria-label="结束时间" :disabled="!editable || busy" />
                <small v-if="start === end">起止时间不能相同</small>
              </el-form-item>
              <el-form-item label="时段内音量">
                <el-slider v-model="timed" show-input :show-input-controls="false" aria-label="时段内音量" /><span>%</span>
              </el-form-item>
            </template>
          </div>
        </div>
      </el-form>
      <p class="hint" v-if="dirty">请先保存「屏显与语音」中的设置，再下发亮度或音量。</p>
      <p class="hint" v-else-if="blocked">相机须在线、已验证通信且没有待处理的屏显指令。</p>
    </template>
  </section>
</template>

<script setup lang="ts">
import request from '@/config/axios'
import { ElMessage, ElMessageBox } from 'element-plus'
const props = defineProps<{
  deviceId: number; channelNo: number; addressNo: number; name: string
  editable: boolean; blocked: boolean; dirty: boolean
}>()
const emit = defineEmits<{ sent: []; busy: [value: boolean] }>()
type Levels = {
  brightness?: number; speechVolume?: number; videoVolume?: number
  timedEnabled?: boolean; startMinute?: number; endMinute?: number; timedVolume?: number
}
const url = '/parking/device/hx/led/levels'
const params = { deviceId: props.deviceId, channelNo: props.channelNo, addressNo: props.addressNo }
const brightness = ref(50)
const speech = ref(50)
const video = ref(10)
const timed = ref(20)
const mode = ref<'keep' | 'on' | 'off'>('keep')
const start = ref('22:00')
const end = ref('07:00')
const busy = ref(false)
const loading = ref(true)
const failed = ref(false)
let closed = false
onBeforeUnmount(() => { closed = true })
const disabled = computed(() => props.blocked || props.dirty || !props.editable || loading.value || failed.value)
const validLight = computed(() => Number.isInteger(brightness.value) && brightness.value >= 10 && brightness.value <= 100)
const validVolume = computed(() => [speech.value, video.value, timed.value].every(v => Number.isInteger(v) && v >= 0 && v <= 100)
  && (mode.value !== 'on' || !!start.value && !!end.value && start.value !== end.value))
const time = (n: number) => [Math.floor(n / 60), n % 60].map(v => String(v).padStart(2, '0')).join(':')
function minutes(text: string) {
  const [hour, minute] = text.split(':').map(Number)
  return hour * 60 + minute
}
async function load() {
  loading.value = true
  try {
    const v = await request.get<Levels>({ url, params })
    brightness.value = v.brightness ?? 50
    speech.value = v.speechVolume ?? 50
    video.value = v.videoVolume ?? 10
    timed.value = v.timedVolume ?? 20
    mode.value = v.timedEnabled == null ? 'keep' : v.timedEnabled ? 'on' : 'off'
    start.value = time(v.startMinute ?? 1320)
    end.value = time(v.endMinute ?? 420)
    failed.value = false
  } catch { failed.value = true } finally { loading.value = false }
}
onMounted(load)
async function apply(light: boolean) {
  if (busy.value || disabled.value || !(light ? validLight.value : validVolume.value)) return
  const data: Levels = light ? { brightness: brightness.value } : { speechVolume: speech.value, videoVolume: video.value }
  let description = light ? '显示亮度 ' + brightness.value + '%' : '播报音量 ' + speech.value + '%，广告视频音量 ' + video.value + '%'
  if (!light) {
    if (mode.value !== 'keep') data.timedEnabled = mode.value === 'on'
    if (mode.value === 'on') {
      data.startMinute = minutes(start.value)
      data.endMinute = minutes(end.value)
      data.timedVolume = timed.value
      description += '，' + start.value + ' 至 ' + end.value + ' 音量 ' + timed.value + '%'
    } else description += mode.value === 'off' ? '，关闭分时音量' : '，保持原分时设置'
  }
  busy.value = true
  emit('busy', true)
  try {
    const ok = await ElMessageBox.confirm(
      props.name + ' · 485-' + params.channelNo + ' · 屏地址 ' + params.addressNo + '。' + description + '。',
      light ? '调整显示亮度' : '调整音量', { confirmButtonText: '确认下发', cancelButtonText: '取消' }
    ).catch(() => false)
    if (!ok || closed || disabled.value) return
    await request.post({ url, params, data })
    emit('sent')
    ElMessage.success('已提交，请查看下行记录并核对现场效果')
  } finally {
    busy.value = false
    emit('busy', false)
  }
}
</script>

<style scoped>
.volume-grid { display: grid; gap: 18px; grid-template-columns: repeat(2, minmax(0, 1fr)); }
.levels :deep(.el-form-item) { margin-bottom: 10px; }
@media (max-width: 820px) { .volume-grid { grid-template-columns: 1fr; gap: 0; } }
.section-title { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
.hint { font-size: 13px; color: var(--el-text-color-secondary); margin: 0 0 10px; }
.levels :deep(.el-form-item__content) { gap: 8px; }
.levels :deep(.el-slider) { flex: 1; min-width: 150px; margin-left: 8px; }
.levels :deep(.el-slider__input) { width: 65px; }
input { color: inherit; background: var(--el-bg-color); padding: 4px; border: 1px solid var(--el-border-color); border-radius: 4px; }
small { color: var(--el-color-danger); }
</style>

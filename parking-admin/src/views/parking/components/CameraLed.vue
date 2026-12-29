<template>
  <section v-show="section === 'display'">
    <div class="qr-line">
      <b>车道二维码</b>
      <el-button type="primary" plain :loading="sendingQr" :disabled="!editable || !form || busy || adjusting || blocked || dirty"
        @click="downloadQr">下载二维码到识别机</el-button>
      <span>{{ dirty && form ? '请先保存串口和屏地址设置' : '按车道方向通过 RS485 下发至 ' + boardName }}</span>
    </div>
    <strong>{{ boardName }} · RS485</strong>
    <el-form v-if="form" label-width="96px" :disabled="!editable || busy || adjusting">
      <div class="led-grid">
        <el-form-item label="语音播报"><el-switch v-model="form.voice" /></el-form-item>
        <el-form-item v-if="!fangKong" label="余位显示">
          <el-switch v-model="form.vacancyEnabled" aria-label="余位显示" />
        </el-form-item>
        <el-form-item label="透传串口">
          <el-radio-group v-model="form.channelNo">
            <el-radio-button :value="1">485-1</el-radio-button>
            <el-radio-button :value="2">485-2</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="屏地址">
          <el-input-number v-model="form.addressNo" :min="0" :max="255" :precision="0" />
        </el-form-item>
        <el-form-item label="显示秒数">
          <el-input-number v-model="form.secondsOn" :min="6" :max="60" :precision="0" />
        </el-form-item>
      </div>
      <div v-if="!fangKong && form.vacancyEnabled" class="hint">保存后，屏幕空闲时常显本车场剩余车位，随在场车辆数自动更新。缴费二维码优先显示。</div>
      <div v-if="fangKong" class="hint">方控默认地址 100，波特率 9600，无校验，1 位停止位。适用于未加密卡，语音使用原厂语音目录。</div>
      <div class="hint">请先在相机启用对应串口的透传模式，串口参数与屏幕保持一致。自动提示仅对已联调的主相机生效。测试使用已保存的设置。</div>
      <el-button type="primary" :disabled="!valid" @click="save">保存设置</el-button>
      <el-button :disabled="blocked || dirty" @click="test">发送屏显{{ form.voice ? '和语音' : '' }}测试</el-button>
    </el-form>
    <span v-else>正在读取屏显设置…</span>
  </section>
  <section v-show="section === 'levels'">
    <span v-if="!target">正在读取屏显设置…</span>
    <S100Levels v-if="!fangKong && target" :key="target.channelNo + '-' + target.addressNo"
      v-bind="target" :device-id="deviceId" :name="name" :editable="editable"
      :blocked="blocked || busy" :dirty="dirty" @sent="emit('sent')" @busy="adjusting = $event" />
  </section>
</template>
<script setup lang="ts">
import { h } from 'vue'
import S100Levels from './S100Levels.vue'
import request from '@/config/axios'
import { ElMessage, ElMessageBox } from 'element-plus'
const props = defineProps<{ section: string; fangKong: boolean; deviceId: number; name: string; editable: boolean; blocked: boolean }>()
const boardName = computed(() => props.fangKong ? '方控（4×4 横屏 / 小竖屏）' : 'S100 控制卡')
const emit = defineEmits<{ sent: [] }>()
type Settings = { voice: boolean; vacancyEnabled: boolean; channelNo: number; addressNo: number; secondsOn: number }
const form = ref<Settings>()
const saved = ref('')
const adjusting = ref(false)
const target = computed(() => {
  if (!saved.value) return
  const { channelNo, addressNo } = JSON.parse(saved.value) as Settings
  return { channelNo, addressNo }
})
const busy = ref(false)
let closed = false
onBeforeUnmount(() => { closed = true })
const url = '/parking/device/hx/led'
const params = { deviceId: props.deviceId }
const dirty = computed(() => JSON.stringify(form.value) !== saved.value)
const valid = computed(() => Number.isInteger(form.value?.addressNo) && Number.isInteger(form.value?.secondsOn))
onMounted(async () => {
  form.value = await request.get<Settings>({ url, params })
  form.value.vacancyEnabled ??= false
  saved.value = JSON.stringify(form.value)
})
async function save() {
  busy.value = true
  try {
    await request.post({ url, params, data: form.value })
    saved.value = JSON.stringify(form.value)
    ElMessage.success('屏显设置已保存')
  } finally { busy.value = false }
}
type QrPage = { laneId: number; direction: 'ENTRY' | 'EXIT'; url: string; channelNo: number; addressNo: number }
const sendingQr = ref(false)
async function downloadQr() {
  if (!form.value || busy.value || props.blocked || !props.editable || dirty.value) return
  busy.value = sendingQr.value = true
  try {
    const endpoint = url + '/qr'
    const page = await request.get<QrPage>({ url: endpoint, params })
    if (closed || props.blocked) return
    const purpose = page.direction === 'ENTRY' ? '无牌车扫码入场' : '出口扫码缴费'
    const local = ['localhost', '127.0.0.1', '[::1]'].includes(new URL(page.url).hostname)
    const ok = await ElMessageBox.confirm(h('div', { style: 'overflow-wrap:anywhere' }, [
      h('div', props.name + ' · 485-' + page.channelNo + ' · 屏地址 ' + page.addressNo),
      h('p', purpose + ' · ' + page.url),
      h('div', '将替换当前屏幕内容，持续显示至其他指令切换。'),
      local ? h('strong', { style: 'color:var(--el-color-danger)' }, '本机预览码仅供屏显测试，手机无法访问。') : null
    ]), '下载二维码到识别机', { confirmButtonText: '确认下发', cancelButtonText: '取消' }).catch(() => false)
    if (!ok || closed || props.blocked || !props.editable) return
    await request.post({ url: endpoint, params, data: page })
    emit('sent')
    ElMessage.success('二维码指令已提交，请查看相机应答并核对现场屏幕')
  } finally { busy.value = sendingQr.value = false }
}
async function test() {
  if (!form.value || props.blocked || dirty.value) return
  busy.value = true
  try {
    const text = form.value.voice ? '显示测试文字并播报“欢迎光临”' : '显示测试文字'
    const ok = await ElMessageBox.confirm(
      props.name + ' 的 485-' + form.value.channelNo + ' 将' + text + '，请确认已接好显示屏。',
      '现场屏显测试', { confirmButtonText: '确认发送', cancelButtonText: '取消' }
    ).catch(() => false)
    if (!ok || closed || props.blocked) return
    await request.post({ url: url + '/test', params })
    emit('sent')
    ElMessage.success('已发送，请查看相机反馈并核对现场效果')
  } finally { busy.value = false }
}
</script>
<style scoped>
.qr-line { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; padding-bottom: 12px; margin-bottom: 12px; border-bottom: 1px solid var(--el-border-color-lighter); }
.qr-line span { color: var(--el-text-color-secondary); font-size: 13px; }
.led-grid { display: grid; margin-top: 10px; grid-template-columns: repeat(auto-fit, minmax(min(100%, 290px), 1fr)); }
.led-grid :deep(.el-form-item) { margin-bottom: 10px; }
.hint { font-size: 13px; margin: 0 0 10px; color: var(--el-text-color-secondary); line-height: 1.65; }
</style>

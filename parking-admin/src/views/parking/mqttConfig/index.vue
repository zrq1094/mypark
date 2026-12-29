<template>
  <section v-loading="busy" class="broker">
    <header>
      <h1>MQTT 配置</h1>
      <el-button :icon="Refresh" @click="load">重新加载</el-button>
    </header>
    <div v-if="current" class="columns">
      <ContentWrap>
        <h2>设备服务器</h2>
        <p>所有停车场共用此连接。修改后，设备也需要连接到同一台服务器。</p>
        <el-form label-position="top" :disabled="!current.enabled" @submit.prevent>
          <el-form-item label="服务器地址" required>
            <el-input v-model.trim="form.url" maxlength="300" placeholder="ssl://mqtt.example.com:8883" />
            <small>{{ current.requireTls ? '当前环境仅允许 ssl://' : '支持 tcp:// 和 ssl://' }}，请填写后端可访问的主机和端口。</small>
          </el-form-item>
          <el-form-item label="用户名" required>
            <el-input v-model.trim="form.username" maxlength="128" autocomplete="off" />
          </el-form-item>
          <el-form-item label="密码" :required="changedIdentity">
            <el-input v-model="form.password" type="password" show-password autocomplete="new-password"
              maxlength="256" :placeholder="changedIdentity ? '更换服务器或用户名后需输入密码' : '已设置，留空保留原密码'" />
          </el-form-item>
          <el-form-item label="客户端 ID" required>
            <el-input v-model.trim="form.clientId" maxlength="128" />
          </el-form-item>
          <el-form-item label="心跳间隔（秒）" required>
            <el-input-number v-model="form.keepAlive" :min="10" :max="600" :precision="0" />
          </el-form-item>
          <div class="actions">
            <el-button type="primary" @click="apply('save')">保存并应用</el-button>
            <el-button @click="apply('test')">测试连接</el-button>
            <el-button v-if="current.custom" link @click="apply('reset')">恢复默认配置</el-button>
          </div>
        </el-form>
        <el-alert v-if="result" :title="result" type="success" show-icon :closable="false" class="mt-16px" />
      </ContentWrap>
      <aside>
        <ContentWrap>
          <div class="status">
            <h2>当前连接</h2>
            <el-tag :type="current.connected ? 'success' : 'info'">
              {{ !current.enabled ? '未启用' : current.connected ? '已连接' : '未连接' }}
            </el-tag>
          </div>
          <p v-if="!current.enabled">服务端已禁用 MQTT，请先启用服务端连接。</p>
          <dl>
            <dt>配置来源</dt><dd>{{ current.custom ? '后台配置' : '部署默认配置' }}</dd>
            <dt>服务器地址</dt><dd>{{ current.url }}</dd>
            <dt>客户端 ID</dt><dd>{{ current.clientId }}</dd>
          </dl>
        </ContentWrap>
        <ContentWrap>
          <h2>设备通信</h2>
          <dl>
            <dt>协议</dt><dd>MQTT 3.1.1 · 订阅 QoS 1</dd>
            <dt>芊熠注册</dt><dd><code>/serverAll</code></dd>
            <dt>芊熠标准上报</dt><dd><code>/产品标识/设备编号/user/update</code></dd>
            <dt>芊熠标准下行</dt><dd><code>/产品标识/设备编号/user/get</code></dd>
            <dt>芊熠无产品标识上报</dt><dd><code>/设备编号/user/update</code></dd>
            <dt>芊熠无产品标识下行</dt><dd><code>/设备编号/user/get</code> · 按注册或心跳自动识别</dd>
            <dt>芊熠原上报</dt><dd><code>aiot/plate/设备编号</code> · QoS 0 或 1</dd>
            <dt>芊熠应答</dt><dd><code>device/plate/设备编号</code> · 控制和应答共用此主题</dd>
            <dt>华夏相机上报</dt><dd><code>/device/+/update</code> · QoS 0 或 1</dd>
            <dt>华夏心跳应答</dt><dd><code>/device/设备编号/get</code></dd>
            <dt>通用上行订阅</dt><dd><code>parking/+/up/+</code></dd>
            <dt>通用下行主题</dt><dd><code>parking/设备编号/down/指令</code></dd>
          </dl>
          <p>测试使用临时客户端验证连接，不发送设备指令。B30 使用独立配置。</p>
        </ContentWrap>
      </aside>
    </div>
  </section>
</template>

<script setup lang="ts">
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { readBroker, resetBroker, saveBroker, testBroker, type BrokerState } from '@/api/parking/mqttConfig'

defineOptions({ name: 'ParkingMqttConfig' })
const current = ref<BrokerState>()
const form = reactive({ url: '', username: '', password: '', clientId: '', keepAlive: 30 })
const busy = ref(false)
const result = ref('')
const changedIdentity = computed(() =>
  form.url !== current.value?.url || form.username !== current.value?.username)
watch(form, () => { result.value = '' })

function display(state: BrokerState) {
  current.value = state
  const { url, username, clientId, keepAlive } = state
  Object.assign(form, { url, username, clientId, keepAlive, password: '' })
  result.value = ''
}
async function load() {
  busy.value = true
  try { display(await readBroker()) } finally { busy.value = false }
}
async function apply(action: 'test' | 'save' | 'reset') {
  if (action !== 'reset') {
    if (!form.url || !form.username || !form.clientId || !form.keepAlive || (changedIdentity.value && !form.password)) {
      ElMessage.warning('请填写完整的连接参数')
      return
    }
  }
  if (action !== 'test') {
    const ok = await ElMessageBox.confirm('应用后所有停车场的设备连接将短暂中断并重新建立，是否继续？',
      action === 'reset' ? '恢复部署默认配置' : '保存并应用', { type: 'warning' }).catch(() => false)
    if (!ok) return
  }
  busy.value = true
  result.value = ''
  try {
    if (action === 'test') {
      const ms = await testBroker({ ...form })
      result.value = '连接测试成功，耗时 ' + ms + ' ms，当前配置未更改'
    } else {
      display(action === 'reset' ? await resetBroker() : await saveBroker({ ...form }))
      ElMessage.success('已应用配置')
    }
  } finally { busy.value = false }
}
onMounted(load)
onDeactivated(() => { form.password = '' })
</script>

<style scoped>
.broker { max-width: 1120px; margin: auto; min-height: 280px; }
header, .status, .actions { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
header { margin-bottom: 16px; }
h1, h2 { margin: 0; font-weight: 600; }
h1 { font-size: 21px; }
h2 { font-size: 16px; }
p, small, dt { color: var(--el-text-color-secondary); line-height: 1.65; }
p { font-size: 14px; margin: 10px 0 20px; }
small { margin-top: 5px; }
.columns { display: grid; grid-template-columns: minmax(0, 1.7fr) minmax(300px, 1fr); gap: 18px; }
.actions { justify-content: flex-start; flex-wrap: wrap; padding-top: 6px; }
.actions .el-button { margin: 0; }
dl { margin: 0; font-size: 14px; }
dt { margin-top: 16px; font-size: 13px; }
dd { margin: 3px 0 0; overflow-wrap: anywhere; }
aside p { margin: 18px 0 0; }
@media (max-width: 840px) { .columns { grid-template-columns: minmax(0, 1fr); } }
</style>

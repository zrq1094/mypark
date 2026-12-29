<template>
  <ContentWrap>
    <div class="heading">
      <label>停车场</label>
      <ProjectSelect :model-value="projectId" :projects="projects" placeholder="选择停车场"
        :disabled="busy" class="w-240px" @update:model-value="change" />
      <el-tag v-if="saved" :type="saved.revision ? 'success' : 'info'">
        {{ saved.revision ? '使用项目配置' : '使用部署配置' }}
      </el-tag>
    </div>
    <el-empty v-if="!projectId && !busy" description="请选择有管理权限的停车场" />
    <el-form v-if="saved" v-loading="busy" :disabled="busy" label-position="top" @submit.prevent="save">
      <div class="block">
        <h3>车道扫码</h3>
        <el-form-item label="车主扫码页面地址" required>
          <el-input v-model.trim="form.page" placeholder="https://parking.example.com/h5/lane.html" maxlength="128" />
          <small>填写完整页面地址，不带查询参数或 #。修改后需重新下载或下发车道二维码。</small>
        </el-form-item>
        <el-form-item label="身份识别方式">
          <el-radio-group v-model="form.mode">
            <el-radio-button value="WECHAT">微信授权</el-radio-button>
            <el-radio-button v-if="saved.dev" value="TEST">浏览器测试</el-radio-button>
            <el-radio-button value="OFF">停用扫码</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-alert v-if="form.mode === 'TEST'" title="仅限开发环境。使用浏览器识别车辆，不绑定微信，也不发起真实支付。" type="warning" :closable="false" />
        <el-alert v-if="!saved.revision && saved.envCredentials" type="warning" :closable="false"
          title="部署密钥不会复制到项目。首次启用项目配置时请重新录入凭据。" />
      </div>
      <div class="block" v-if="form.mode === 'WECHAT'">
        <h3>微信公众号</h3>
        <div class="fields">
          <el-form-item label="服务号 AppID" required>
            <el-input v-model.trim="form.appId" placeholder="wx 开头的服务号 AppID" maxlength="18" />
          </el-form-item>
          <el-form-item label="AppSecret" required>
            <el-input v-model.trim="form.secret" type="password" autocomplete="new-password" :placeholder="hint(saved.hasSecret)" maxlength="128" />
          </el-form-item>
        </div>
        <small>网页授权域名应设置为 {{ domain || '扫码页面的域名' }}。入口和出口使用同一个服务号。</small>
        <div class="switch-row">
          <h3>微信支付 JSAPI</h3>
          <el-switch v-model="form.pay" active-text="启用" inactive-text="停用" />
        </div>
        <div v-if="form.pay">
          <div class="fields">
            <el-form-item label="微信支付商户号" required><el-input v-model.trim="form.merchant" maxlength="32" /></el-form-item>
            <el-form-item label="商户 API 证书序列号" required><el-input v-model.trim="form.serial" maxlength="64" /></el-form-item>
            <el-form-item label="微信支付公钥 ID" required><el-input v-model.trim="form.publicId" placeholder="PUB_KEY_ID_…" maxlength="96" /></el-form-item>
            <el-form-item label="API v3 密钥" required>
              <el-input v-model="form.apiKey" type="password" autocomplete="new-password" maxlength="32" :placeholder="hint(saved.hasApiKey, '32 位密钥')" />
            </el-form-item>
            <el-form-item v-for="key in pemKeys" :key="key" :label="key==='privatePem'?'商户私钥 apiclient_key.pem':'微信支付公钥 PEM'" required>
              <input type="file" accept=".pem" :key="generation + key" @change="readPem($event,key)" />
              <small>{{ form[key] ? '已选择新文件，保存后生效' : hint(key==='privatePem'?saved.hasPrivate:saved.hasPublic, '请选择 PEM 文件') }}</small>
            </el-form-item>
          </div>
          <small>支付授权目录为 {{ directory || '扫码页面所在目录' }}。付款结果由服务器校验微信通知后确认。</small>
        </div>
      </div>
      <div class="actions">
        <el-button type="primary" :loading="busy" @click="save">保存配置</el-button>
        <el-button @click="load">取消修改</el-button>
        <span>仅对所选停车场生效，已保存的密钥不回显。</span>
      </div>
    </el-form>
  </ContentWrap>
</template>
<script setup lang="ts">
import request from '@/config/axios'
import { projectOptions, type CatalogItem } from '@/api/parking/catalog'
import ProjectSelect from '../components/ProjectSelect.vue'
import { ElMessageBox, ElMessage } from 'element-plus'
defineOptions({ name: 'ParkingWechatConfig' })
type View = {
  revision: number; page: string; mode: string; appId: string; pay: boolean; merchant: string
  serial: string; publicId: string; dev: boolean; envCredentials: boolean
  hasSecret: boolean; hasApiKey: boolean; hasPrivate: boolean; hasPublic: boolean
}
const url = '/parking/wechat-config'
const projects = ref<CatalogItem[]>([])
const projectId = ref<number>()
const saved = ref<View>()
const blank = () => ({ revision:0, page:'', mode:'OFF', appId:'', pay:false, merchant:'', serial:'', publicId:'',
  secret:'', apiKey:'', privatePem:'', publicPem:'' })
const form = ref(blank())
const busy = ref(false)
const generation = ref(0)
const pemKeys = ['privatePem','publicPem'] as const
const hint = (exists:boolean, empty='请输入密钥') => exists ? '已配置，留空保持不变' : empty
const domain = computed(() => { try { return new URL(form.value.page).hostname } catch { return '' } })
const directory = computed(() => { try { return new URL('.', form.value.page).href } catch { return '' } })
const dirty = ref(false)
watch(form, () => { dirty.value = true }, {deep:true, flush:'sync'})
async function readPem(event: Event, key: typeof pemKeys[number]) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  const current = form.value
  current[key]=''
  if (!file) return
  if (file.size>16384 || !file.name.toLowerCase().endsWith('.pem')) {
    input.value=''
    ElMessage.error('请选用 16 KB 以内的 PEM 文件')
    return
  }
  const text=await file.text()
  if (input.files?.[0]===file) current[key]=text.trim()
}
async function change(id?: number) {
  if (id === projectId.value || busy.value) return
  if (dirty.value) {
    try { await ElMessageBox.confirm('切换停车场会放弃未保存的修改，是否继续？','切换停车场') } catch { return }
  }
  projectId.value=id
  await load()
}
async function load() {
  saved.value=undefined
  form.value=blank()
  dirty.value=false
  generation.value++
  if (!projectId.value) return
  busy.value=true
  try {
    const data=await request.get<View>({url,params:{projectId:projectId.value}})
    const {revision,page,mode,appId,pay,merchant,serial,publicId}=data
    form.value={...blank(),revision,page,mode,appId,pay,merchant,serial,publicId}
    saved.value=data
    dirty.value=false
  } finally { busy.value=false }
}
async function save() {
  if (!projectId.value || busy.value || !saved.value) return
  const data={...form.value, pay:form.value.mode==='WECHAT' && form.value.pay}
  if (data.pay && !saved.value.pay) {
    try { await ElMessageBox.confirm('启用后车主可发起真实微信支付，请确认商户和收款项目一致。','启用微信支付',{type:'warning'}) } catch { return }
  }
  busy.value=true
  try {
    await request.put({url,params:{projectId:projectId.value},data})
    ElMessage.success('配置已保存')
    await load()
  } finally { busy.value=false }
}
onMounted(async()=>{
  projects.value=await projectOptions()
  await change(projects.value[0]?.id)
})
</script>
<style scoped>
.heading,.actions,.switch-row{display:flex;align-items:center;gap:14px;flex-wrap:wrap}
.heading{padding:4px 0 18px}
form{max-width:940px}
.block,.actions{border-top:1px solid var(--el-border-color-lighter);padding:20px 0}
h3{margin:0 0 16px;font-size:16px}
.fields{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));column-gap:22px}
.switch-row{margin:20px 0 14px;border-top:1px solid var(--el-border-color-lighter);padding-top:18px}
.switch-row h3{margin:0}
small,.actions span{display:block;color:var(--el-text-color-secondary);font-size:13px;line-height:1.7}
input[type=file]{max-width:100%}
.el-alert{margin-top:10px}
@media(max-width:760px){.fields{grid-template-columns:1fr}}
</style>

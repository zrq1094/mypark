<template>
  <section>
    <h1 class="mt-0 text-24px">项目权限</h1>
    <ContentWrap>
      <el-form inline @submit.prevent="loadUserGrants">
        <el-form-item label="用户">
          <el-select v-model="userId" filterable clearable placeholder="选择当前项目的用户"
            class="w-260px" @change="loadUserGrants">
            <el-option v-for="user in users" :key="user.id" :label="user.nickname" :value="user.id!" />
          </el-select>
        </el-form-item>
      </el-form>
      <el-table v-if="userId" :data="projects" v-loading="loading" empty-text="暂无项目">
        <el-table-column prop="name" label="项目" min-width="180" />
        <el-table-column prop="code" label="项目编码" min-width="150" />
        <el-table-column label="允许访问" width="120">
          <template #default="{ row }">
            <el-switch :model-value="granted.includes(row.id)" :disabled="saving !== undefined"
              :loading="saving === row.id" @change="(value) => update(row.id, Boolean(value))" />
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-else description="选择用户后查看项目权限" />
    </ContentWrap>
  </section>
</template>

<script setup lang="ts">
import { changeProjectGrant, getProjectGrants, projectOptions } from '@/api/parking/catalog'
import type { CatalogItem } from '@/api/parking/catalog'
import { getSimpleUserList } from '@/api/system/user'
import type { UserVO } from '@/api/system/user'

defineOptions({ name: 'ParkingGrant' })
const users = ref<UserVO[]>([])
const projects = ref<CatalogItem[]>([])
const userId = ref<number>()
const granted = ref<number[]>([])
const loading = ref(false)
const saving = ref<number>()

async function loadUserGrants() {
  const selected = userId.value
  granted.value = []
  if (!selected) return
  loading.value = true
  try {
    const current = await getProjectGrants(selected)
    if (selected === userId.value) granted.value = current
  } finally {
    if (selected === userId.value || !userId.value) loading.value = false
  }
}

async function update(projectId: number, enabled: boolean) {
  const selected = userId.value
  if (!selected) return
  saving.value = projectId
  try {
    await changeProjectGrant(selected, projectId, enabled)
    if (selected === userId.value) await loadUserGrants()
  } finally {
    saving.value = undefined
  }
}

onMounted(async () => {
  const [options, list] = await Promise.all([projectOptions(), getSimpleUserList()])
  projects.value = options
  users.value = list.filter((user) => Boolean(user.id))
})
</script>

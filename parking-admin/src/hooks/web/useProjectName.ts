import { computed, ref } from 'vue'
import { getTenantList } from '@/api/system/tenant'
import { getTenantId, getVisitTenantId } from '@/utils/auth'

type Project = { id: number; name: string }
export const projects = ref<Project[]>([])
const activeId = ref(0)
export const activeProjectName = computed(
  () => projects.value.find((p) => p.id === activeId.value)?.name || ''
)

export function syncActiveProject() {
  activeId.value = Number(getVisitTenantId() || getTenantId() || 1)
}

let pending: Promise<Project[]> | undefined
export function loadProjects(): Promise<Project[]> {
  if (!pending) {
    pending = getTenantList()
      .then((list: Project[]) => (projects.value = list))
      .finally(() => { pending = undefined })
  }
  return pending!
}

export function renameProject(id: number, name: string) {
  const project = projects.value.find((p) => p.id === id)
  if (project) project.name = name.trim()
}

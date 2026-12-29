import request from '@/config/axios'

export type Kind = 'project' | 'area' | 'lane' | 'device'

export interface CatalogItem {
  id: number
  code: string
  name: string
  enabled: boolean
  projectId?: number
  areaId?: number
  ossServiceId?: number
  laneId?: number
  laneName?: string
  ownerProjectId?: number
  areaKind?: 'INNER' | 'OUTER'
  capacity?: number
  timezone?: string
  address?: string
  latitude?: number
  longitude?: number
  clearCoordinates?: boolean
  direction?: 'ENTRY' | 'EXIT'
  brand?: string
  boardType?: 'NONE' | 'S100' | 'FK'
  webrtcUrl?: string
  model?: string
  protocolVersion?: string
  firmwareVersion?: string
  position?: 'PRIMARY' | 'AUXILIARY'
  clientId?: string
  cameraPasswordSet?: boolean
  online?: boolean
  lastHeartbeat?: number
  lastRecognition?: number
}

export type CatalogDraft = Omit<CatalogItem, 'id' | 'online' | 'lastHeartbeat' | 'lastRecognition'> & {
  id?: number
  cameraPassword?: string
  clearCameraPassword?: boolean
}

export interface CatalogQuery {
  pageNo: number
  pageSize: number
  name?: string
  projectId?: number
  areaId?: number
  ossServiceId?: number
  laneId?: number

  enabled?: boolean
}

export const catalogPage = (kind: Kind, params: CatalogQuery) =>
  request.get<{ list: CatalogItem[]; total: number }>({ url: '/parking/' + kind + '/page', params })

export const catalogDetail = (kind: Kind, id: number) =>
  request.get<CatalogItem>({ url: '/parking/' + kind + '/get', params: { id } })

export const saveCatalog = (kind: Kind, data: CatalogDraft) =>
  data.id
    ? request.put({ url: '/parking/' + kind + '/update', data })
    : request.post({ url: '/parking/' + kind + '/create', data })

export const projectOptions = () =>
  request.get<CatalogItem[]>({ url: '/parking/project/options' })

export const getProjectGrants = (userId: number) =>
  request.get<number[]>({ url: '/parking/grant/list', params: { userId } })

export const changeProjectGrant = (userId: number, projectId: number, enabled: boolean) =>
  request.put({ url: '/parking/grant/change', data: { userId, projectId, enabled } })

export const deleteCatalog = (kind: Kind, id: number) =>
  request.delete({ url: '/parking/' + kind + '/delete', params: { id } })

export interface OwnerProject { id: number; name: string }
export const ownerProjects = () =>
  request.get<OwnerProject[]>({ url: '/parking/project/owners' })

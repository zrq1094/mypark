import request from '@/config/axios'

export interface Totals {
  realCents: number
  mockCents: number
  receivableCents: number
  entries: number
  exits: number
  present: number
  monthly: number
  online: number
  offline: number
  exceptions: number
  unpaid: number
}

export interface WorkbenchLane {
  laneId: number
  name: string
  direction: 'ENTRY' | 'EXIT'
  frameCommandId?: string
  deviceId?: number
  webrtcUrl?: string
  brand?: string
  online?: boolean
  passageId?: number
  popupSeconds?: number
  recordTimeoutEntry?: boolean | number
  popupTimeoutAt?: string
  recognitionAgeMs?: number
  approvalPending?: boolean | number
  chargePending?: boolean | number
  plateColor?: string
  plateNo?: string
  vehicleType?: string
  imageId?: number
  plateImageId?: number
  ossFullId?: number
  ossPlateId?: number
  ossServiceId?: number
  ossUpdatedAt?: string | number
  recognizedAt?: string | number
  entryAt?: string | number
  exitAt?: string | number
  elapsedSeconds?: number
  orderId?: number
  orderStatus?: string
  dueCents?: number
  discountCents?: number
  paidCents?: number
  commandStatus?: string
  simulated?: boolean
}

export interface Overview {
  totals: Totals
  trend: Array<{ date: string; values: Totals }>
  projects: Array<{ id: number; name: string; values: Totals }>
  latestPassage: Array<{ projectName: string; projectId: number; plateNo: string; direction: string; occurredAt: string | number }>
  alarms: Array<{ deviceName: string; detail: string; occurredAt: string | number }>
}

export const overview = (projectId?: number) =>
  request.get<Overview>({ url: '/parking/dashboard/overview', params: { projectId } })

export const workbenchLanes = (projectId: number) =>
  request.get<WorkbenchLane[]>({ url: '/parking/workbench/lanes', params: { projectId } })

export interface WorkbenchSnapshot {
  settings: import('./settings').ProjectSettings
  capacity: number
  remainingSpaces: number
  lanes: WorkbenchLane[]
}

export const workbenchSnapshot = (projectId: number) =>
  request.get<WorkbenchSnapshot>({ url: '/parking/workbench/snapshot', params: { projectId } })

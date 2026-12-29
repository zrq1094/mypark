import request from '@/config/axios'

export type GateMode = 'DENY' | 'AUTO' | 'MANUAL'
export type NoEntryMode = 'INHERIT' | 'AUTO' | 'MINIMUM' | 'DENY' | 'RECENT'
export interface GateRule {
  typeId: number
  category: string
  name: string
  typeCode: number
  mode: GateMode
  noEntryMode: NoEntryMode
  recentMinutes?: number | null
  minimumCents?: number | null
}
const base = '/parking/lane/gate'
export const getGateRules = (laneId: number) =>
  request.get<GateRule[]>({ url: base + '/list', params: { laneId } })
export const saveGateRules = (laneId: number, rules: Pick<GateRule, 'typeId' | 'mode' | 'noEntryMode' | 'recentMinutes' | 'minimumCents'>[]) =>
  request.put({ url: base + '/save', data: { laneId, rules } })
export const getPopup = (laneId: number) =>
  request.get<{ seconds: number; recordEntry: boolean }>({ url: base + '/popup-settings', params: { laneId } })
export const savePopup = (laneId: number, seconds: number, recordEntry: boolean) =>
  request.put({ url: base + '/popup', params: { laneId, seconds, recordEntry } })
export const expirePopup = (projectId: number, passageId: number) =>
  request.post({ url: '/parking/workbench/popup-timeout', params: { projectId, passageId } })
export const approveGate = (projectId: number, passageId: number) =>
  request.post({ url: base + '/approve', params: { projectId, passageId } })

export interface LaneTarget { id: number; name: string; code: string; enabled: boolean }
export const laneTargets = (laneId: number) =>
  request.get<LaneTarget[]>({ url: base + '/targets', params: { laneId } })
export const applyLaneSettings = (data: {
  laneId: number
  direction: 'ENTRY' | 'EXIT'
  targets: number[]
  seconds?: number
  recordEntry?: boolean
  copyMode?: boolean
  copyMissing?: boolean
  rules?: Pick<GateRule, 'typeId' | 'mode' | 'noEntryMode' | 'recentMinutes' | 'minimumCents'>[]
}) => request.put<number>({ url: base + '/batch', data })

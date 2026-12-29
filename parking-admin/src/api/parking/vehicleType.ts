import request from '@/config/axios'

export interface Category {
  key: string
  label: string
  codes: number[]
}

export interface VehicleType {
  id?: number
  name: string
  category: string
  typeCode: number
  bindings?: { projectId: number; ruleId: number | null }[]
  displayName: string
  entryVoice?: string
  exitVoice?: string
}

const base = '/parking/vehicle-type'
export const getVehicleTypes = () =>
  request.get<{ categories: Category[]; items: VehicleType[] }>({ url: base + '/list' })
export const saveVehicleType = (data: VehicleType) => data.id
  ? request.put({ url: base + '/update', data })
  : request.post({ url: base + '/create', data })
export const deleteVehicleType = (id: number) => request.delete({ url: base + '/delete', params: { id } })

export interface RateOptions {
  rates: { projectId: number; parkName: string; ruleId: number | null; ruleName: string | null }[]
  bindings: { projectId: number; typeId: number; ruleId: number }[]
}
export const getRateOptions = () => request.get<RateOptions>({ url: base + '/fee-options' })

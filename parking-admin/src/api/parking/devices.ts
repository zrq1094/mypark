import request from '@/config/axios'

export interface DeviceMessage {
  id: number
  direction: string
  eventType: string
  topic: string
  qos: number
  plateNo?: string
  rawPayload?: string
  normalizedPayload?: string
  result: string
  recordedAt: number | string
}

export interface DeviceCommand {
  commandId: string
  commandType: string
  status: string
  simulated: boolean
  reason: string
  createdAt: number | string
  repliedAt?: number | string
  responseMillis?: number
}

export interface DevicePresence {
  id: number
  online: boolean
  reason: string
  occurredAt: number | string
}

export const deviceMessages = (params: { deviceId: number; pageNo: number; pageSize: number; type?: string; plate?: string }) =>
  request.get<{ total: number; list: DeviceMessage[] }>({ url: '/parking/device/message/page', params })

export const deviceCommands = (deviceId: number) =>
  request.get<DeviceCommand[]>({ url: '/parking/device/command/recent', params: { deviceId } })

export const devicePresence = (deviceId: number) =>
  request.get<{ total: number; list: DevicePresence[] }>({
    url: '/parking/device/online-log/page', params: { deviceId, pageNo: 1, pageSize: 20 }
  })

export const sendDeviceCommand = (data: { deviceId: number; type: string; reason: string; text?: string }) =>
  request.post<string>({ url: '/parking/device/command/send', data })

export const deviceCapabilities = (deviceId: number) =>
  request.get<string[]>({ url: '/parking/device/capabilities', params: { deviceId } })

export const deviceAlarms = (deviceId: number) =>
  request.get<Array<{ id: number; detail: string; occurredAt: string | number }>>({
    url: '/parking/device/alarm/recent', params: { deviceId }
  })

export function eventTime(value?: string | number) {
  if (typeof value === 'string' && !/(?:Z|[+-]\d\d:\d\d)$/.test(value)) value = value.replace(' ', 'T') + 'Z'
  return value ? new Date(value).toLocaleString() : '—'
}

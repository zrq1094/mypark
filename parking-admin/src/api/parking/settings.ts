import request from '@/config/axios'
import { ElNotification } from 'element-plus'

export interface ProjectSettings {
  releaseDays: number
  province: string
  cancelAllowed: boolean
  moneyDigits: number
  otherSeconds: number
  sameSeconds: number
  recentEnabled: boolean
  recentHours: number
  debtNotice: boolean
  militaryAuto: boolean
  zeroAuto: boolean
  temporaryReentry: boolean
  fullAuto: boolean
  overflowMode: string
}

export const getSettings = (projectId: number) =>
  request.get<ProjectSettings>({ url: '/parking/project/settings', params: { projectId } })

export interface InnerRule { id: number; name: string }
export const getInnerSettings = (projectId: number) =>
  request.get<{ ruleId: number | null; collectHere: boolean; rules: InnerRule[] }>({ url: '/parking/project/inner-settings', params: { projectId } })

export const saveSetting = (projectId: number, field: keyof ProjectSettings | 'innerRuleId', value: string | number | boolean, collectHere?: boolean) =>
  request.put({ url: '/parking/project/settings', data: { projectId, field, value: String(value), collectHere } })

export async function warnDebt(projectId: number, plates: string[]) {
  try {
    const rows = await request.post<{plateNo: string; dueCents: number}[]>({
      url: '/parking/vehicle/debt-notice', data: { projectId, plates }
    })
    if (rows.length) ElNotification.warning({
      title: '停车费未结清，仍可办理',
      message: rows.map(r => r.plateNo + ' 欠费 ' + (r.dueCents / 100).toFixed(2) + ' 元').join('，'),
      duration: 10000
    })
  } catch {
    ElNotification.warning({ title: '未能核对停车欠费', message: '不影响本次办理' })
  }
}

// Always show non-zero cents so the displayed amount matches the order.
export function deskMoney(cents: number | null | undefined, digits = 2, currency = true) {
  if (cents == null) return '—'
  return (cents / 100).toLocaleString('zh-CN', {
    style: currency ? 'currency' : 'decimal', currency: 'CNY',
    minimumFractionDigits: digits, maximumFractionDigits: 2
  })
}

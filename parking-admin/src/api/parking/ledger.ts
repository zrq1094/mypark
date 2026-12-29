import request from '@/config/axios'

export const paymentMethods: Record<string, string> = {
  CASH: '现金', WECHAT: '微信', ALIPAY: '支付宝', RCB: '农商银行'
}

export type LedgerRow = Record<string, string | number | boolean | null | undefined> & { id: number }

export const ledgerPage = (endpoint: string, params: { projectId: number; pageNo: number; pageSize: number; plate?: string
  paymentMethod?: string; chargeType?: string
  entryFromMs?: number; entryToMs?: number; exitFromMs?: number; exitToMs?: number; orderStatus?: string; realtimeOnly?: boolean
  successfulOnly?: boolean; camera?: string; direction?: string; fromMs?: number; toMs?: number; ownerName?: string; mobile?: string; expiresFrom?: string; expiresTo?: string; expiryStatus?: string }) =>
  request.get<{ list: LedgerRow[]; total: number }>({ url: '/parking/' + endpoint, params })

export const mockPaymentEnabled = () => request.get<boolean>({ url: '/parking/payment/mock-enabled' })

export const mockPayment = (data: { projectId: number; orderId: number; amountCents: number; transactionNo: string }) =>
  request.post<{ paymentId: number; simulated: boolean; duplicate: boolean; commandId?: string }>({
    url: '/parking/payment/mock', data
  })

export const saveParkingData = (endpoint: string, data: Record<string, unknown>, update = false) =>
  update ? request.put({ url: '/parking/' + endpoint, data }) : request.post({ url: '/parking/' + endpoint, data })

export interface BillingQuote {
  durationSeconds: number
  billableSeconds: number
  originalCents: number
  paidCents: number
  discountCents: number
  dueCents: number
  ruleVersion: number
}

export const calculateParking = (data: { projectId: number; entryAt: string; cutoffAt: string; paidCents: number; discountCents: number; exempt: boolean; ruleVersion?: number }) =>
  request.post<BillingQuote>({ url: '/parking/billing/calculate', data })

export const yuan = (cents: number | null | undefined) =>
  cents == null ? '—' : new Intl.NumberFormat('zh-CN', { style: 'currency', currency: 'CNY' }).format(cents / 100)

export function minutes(seconds: number | null | undefined) {
  if (seconds == null || !Number.isFinite(seconds) || seconds < 0) return '—'
  return Math.round(seconds * 100 / 60) / 100 + ' 分钟'
}
export const toCents = (amount: number) => Math.round(amount * 100)

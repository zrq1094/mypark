import request from '@/config/axios'

export const terms = [
  { months: 1, label: '月套餐', key: 'monthCents' },
  { months: 3, label: '季套餐', key: 'quarterCents' },
  { months: 6, label: '半年套餐', key: 'halfYearCents' },
  { months: 12, label: '年套餐', key: 'yearCents' }
] as const
export type PriceKey = typeof terms[number]['key']
export type MonthlyRate = { vehicleTypeId: number; name: string } & Record<PriceKey, number | null>
const base = '/parking/monthly-rate'
export const listMonthlyRates = (projectId: number) =>
  request.get<MonthlyRate[]>({ url: base + '/list', params: { projectId } })
export const saveMonthlyRate = (projectId: number, vehicleTypeId: number, prices: Record<PriceKey, number | null>) =>
  request.put({ url: base + '/save', data: { projectId, vehicleTypeId, ...prices } })
export const quoteMonthly = (data: {
  projectId: number; vehicleTypeId: number; months: number; spaceCount: number; startsAt: Date
}) => request.post<{ dueCents: number; unitCents: number; endsAtMillis: number }>({ url: base + '/quote', data })

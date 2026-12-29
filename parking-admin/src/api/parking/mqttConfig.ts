import request from '@/config/axios'

export interface BrokerForm {
  url: string
  username: string
  password: string
  clientId: string
  keepAlive: number
}

export interface BrokerState extends Omit<BrokerForm, 'password'> {
  enabled: boolean
  connected: boolean
  custom: boolean
  requireTls: boolean
}

const url = '/parking/mqtt-config'
export const readBroker = () => request.get<BrokerState>({ url })
export const testBroker = (data: BrokerForm) => request.post<number>({ url: url + '/test', data })
export const saveBroker = (data: BrokerForm) => request.post<BrokerState>({ url: url + '/save', data })
export const resetBroker = () => request.post<BrokerState>({ url: url + '/reset' })

import request from '@/config/axios'

export interface OssOption {
  id: number
  name: string
  enabled: boolean
}
export interface OssRow extends OssOption {
  region: string
  bucket: string
  prefix: string
  lanes: number
}
export type OssForm = Omit<OssRow, 'id' | 'lanes'> & {
  id?: number
  accessKeyId: string
  accessKeySecret: string
}

const base = '/parking/oss'
export const ossOptions = () => request.get<OssOption[]>({ url: base + '/options' })
export const ossList = () => request.get<OssRow[]>({ url: base + '/list' })
export const saveOss = (data: OssForm) => request.post<boolean>({ url: base + '/save', data })
export const deleteOss = (id: number) =>
  request.delete<boolean>({ url: base + '/delete', params: { id } })
export const ossPicture = (projectId: number, passageId: number, plate = false) =>
  request.download<Blob>({ url: base + '/picture', params: { projectId, passageId, plate } })

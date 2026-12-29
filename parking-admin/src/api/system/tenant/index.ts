import request from '@/config/axios'

export interface ProjectForm {
  id?: number
  name: string
  contactName: string
  contactMobile: string
  address: string
}
export interface TenantVO extends ProjectForm {
  id: number
}
export interface TenantPageReqVO extends PageParam {
  name?: string
  contactName?: string
  contactMobile?: string
  address?: string
  createTime?: Date[]
}

export interface TenantExportReqVO {
  name?: string
  contactName?: string
  contactMobile?: string
  address?: string
  createTime?: Date[]
}

// 查询项目列表
export const getTenantPage = (params: TenantPageReqVO) => {
  return request.get({ url: '/system/tenant/page', params })
}

// 查询项目详情
export const getTenant = (id: number) => {
  return request.get({ url: '/system/tenant/get?id=' + id })
}

// 获取项目精简信息列表
export const getTenantList = () => {
  return request.get({ url: '/system/tenant/simple-list' })
}

// 新增项目
export const createTenant = (data: ProjectForm) => {
  return request.post({ url: '/system/tenant/create', data })
}

// 修改项目
export const updateTenant = (data: ProjectForm) => {
  return request.put({ url: '/system/tenant/update', data })
}

// 删除项目
export const deleteTenant = (id: number) => {
  return request.delete({ url: '/system/tenant/delete?id=' + id })
}

// 批量删除项目
export const deleteTenantList = (ids: number[]) => {
  return request.delete({ url: '/system/tenant/delete-list', params: { ids: ids.join(',') } })
}

// 导出项目
export const exportTenant = (params: TenantExportReqVO) => {
  return request.download({ url: '/system/tenant/export-excel', params })
}

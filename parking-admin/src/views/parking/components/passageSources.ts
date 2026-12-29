import type { LedgerRow } from '@/api/parking/ledger'

export function passageSources(row: LedgerRow) {
  const fields: [string, string][] = []
  for (const side of ['entry', 'exit']) {
    const label = side === 'entry' ? '入场' : '出场'
    const source = row[side + 'Source']
    fields.push([label + '方式', source === 'MANUAL' ? '手动' + label : source === 'CAMERA' ? '摄像机识别' : '—'])
    if (source === 'MANUAL') {
      fields.push([label + '操作人', String(row[side + 'Operator'] || '—')])
      fields.push([label + '备注', String(row[side + 'Remark'] || '—')])
    }
  }
  if (row.releaseMethod === 'CASH' || row.releaseMethod === 'WAIVE') {
    fields.push(['放行方式', row.releaseMethod === 'CASH' ? '人工收费' : '免费放行'])
    fields.push(['放行操作人', String(row.releaseOperator || '—')])
  }
  return fields
}

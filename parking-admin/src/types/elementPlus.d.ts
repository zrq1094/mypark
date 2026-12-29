export type ElementPlusSize = 'default' | 'small' | 'large'

export type ElementPlusInfoType = 'success' | 'info' | 'warning' | 'danger'

// Runtime imports are resolved by Vite. Type checking also runs before any dev page is loaded.
declare global {
  const ElMessageBox: typeof import('element-plus')['ElMessageBox']
  const ElTree: typeof import('element-plus')['ElTree']
}

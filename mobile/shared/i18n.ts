import { ref, watchEffect } from 'vue'
import { ApiError } from './api'
import zh from '../../web/src/locales/zh-CN.json'
import en from '../../web/src/locales/en-US.json'
import weightZh from '../../web/src/weight/zh-CN.json'
import weightEn from '../../web/src/weight/en-US.json'

type Lang = 'zh-CN' | 'en-US'
const stored = uni.getStorageSync('icp.mobile.locale')
export const locale = ref<Lang>(
  stored === 'en-US' || stored === 'zh-CN'
    ? stored
    : navigator.language.toLowerCase().startsWith('en')
      ? 'en-US'
      : 'zh-CN',
)
export const tr = (zh: string, en: string) => (locale.value === 'zh-CN' ? zh : en)
export const ledger = import.meta.env.VITE_ICP_APP === 'ledger'
export const product = () => (ledger ? tr('灵账', 'Ling Ledger') : tr('体重打卡', 'Weight Journal'))
export function toggleLanguage() {
  locale.value = locale.value === 'zh-CN' ? 'en-US' : 'zh-CN'
  uni.setStorageSync('icp.mobile.locale', locale.value)
}
watchEffect(() => {
  document.documentElement.lang = locale.value
  document.title = product()
  document.documentElement.dataset.app = ledger ? 'ledger' : 'weight'
})
export function problem(error: unknown): string {
  const code = error instanceof ApiError ? error.code : ''
  const extra: Record<string, string> = {
    MISSING_FIELDS: tr('请填写账号和密码。', 'Enter your username and password.'),
    PASSWORD_MISMATCH: tr('两次输入的密码不一致。', 'The passwords do not match.'),
    BAD_SERVER: tr(
      '请检查 ICP 服务器地址和服务状态。',
      'Check your ICP server address and service status.',
    ),
    BAD_ADDRESS: tr(
      '请输入完整的 HTTPS 或 HTTP 地址，可包含端口号。',
      'Enter a full HTTPS or HTTP address, including the port if needed.',
    ),
    INSECURE_COOKIE: tr(
      '服务器要求通过 HTTPS 发送会话。请改用 HTTPS，或检查调试服务器的 Secure Cookie 配置。',
      'The server requires HTTPS for session cookies. Use HTTPS or check the test server’s Secure cookie setting.',
    ),
    CSRF_INVALID: tr('会话校验失败，请重新登录。', 'Session check failed. Please sign in again.'),
    LOCAL_STORAGE_ERROR: tr('无法读写本机数据库，请检查剩余空间并重试。', 'Cannot access the local database. Check free storage and retry.'),
    SYNC_CONFLICT: tr('数据已有变化，请重新核对后再同步。', 'Data has changed. Review and sync again.'),
    EXPORT_FAILED: tr(
      '未能保存文件，请检查可用空间。',
      'Could not save the file. Check available storage.',
    ),
    EXPORT_CANCELLED: tr('已取消导出。', 'Export cancelled.'),
    APP_DISABLED: tr('此应用已停用。', 'This app is disabled.'),
  }
  const messages: Record<string, string> =
    locale.value === 'zh-CN'
      ? { ...zh.errors, ...weightZh.errors }
      : { ...en.errors, ...weightEn.errors }
  return (
    extra[code] ||
    messages[code] ||
    tr('操作未完成，请稍后重试。', 'Could not complete this action. Please try again.')
  )
}

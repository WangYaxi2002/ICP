import { getPreference, savePreference } from './preferences'
import { createI18n } from 'vue-i18n'
import zh from './locales/zh-CN.json'
import en from './locales/en-US.json'
export type Language = 'zh-CN' | 'en-US'
const stored = getPreference('icp.locale')
const language: Language =
  stored === 'en-US' || stored === 'zh-CN'
    ? stored
    : navigator.language.toLowerCase().startsWith('en')
      ? 'en-US'
      : 'zh-CN'
export const i18n = createI18n({
  legacy: false,
  locale: language,
  fallbackLocale: 'zh-CN',
  messages: {
    'zh-CN': zh,
    'en-US': en,
  },
})
export function setLanguage(l: Language) {
  i18n.global.locale.value = l
  savePreference('icp.locale', l)
  document.documentElement.lang = l
}
document.documentElement.lang = language

import { i18n } from '../i18n'
import zh from './zh-CN.json'
import en from './en-US.json'

i18n.global.mergeLocaleMessage('zh-CN', { admin: zh })
i18n.global.mergeLocaleMessage('en-US', { admin: en })

import { i18n } from '../i18n'
import zh from './zh-CN.json'
import en from './en-US.json'
import boardsZh from './boards/zh-CN.json'
import boardsEn from './boards/en-US.json'

i18n.global.mergeLocaleMessage('zh-CN', { games: zh, gamesBoards: boardsZh })
i18n.global.mergeLocaleMessage('en-US', { games: en, gamesBoards: boardsEn })

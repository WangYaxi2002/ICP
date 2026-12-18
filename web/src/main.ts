import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { ElConfigProvider } from 'element-plus'
import { router } from './router'
import { i18n } from './i18n'
import App from './App.vue'
import 'element-plus/es/components/dialog/style/css'
import './style.css'
createApp(App)
  .use(createPinia())
  .use(router)
  .use(i18n)
  .component('ElConfigProvider', ElConfigProvider)
  .mount('#app')

<script setup lang="ts">
import { computed, watchEffect, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import zh from 'element-plus/es/locale/lang/zh-cn'
import en from 'element-plus/es/locale/lang/en'
import { errorText } from './api'
import { catalogName } from './apps/catalog'
import { useSession } from './session'
const { locale, t } = useI18n(),
  route = useRoute(),
  router = useRouter(),
  session = useSession(),
  problem = ref<unknown>(null)
const elementLocale = computed(() => (locale.value === 'en-US' ? en : zh))
router.onError((e) => {
  problem.value = e
})
router.afterEach(() => {
  problem.value = null
})
watchEffect(() => {
  if (route.name === 'home') {
    document.title = 'ICP · ' + t('general.product')
    return
  }
  const key =
    route.params.section ||
    {
      account: 'account',
      downloads: 'downloads',
      invite: 'invite',
      login: 'login',
      'platform-apps': 'apps',
      weight: 'weight',
      'game-entry': 'games',
      'tenant-games': 'games',
      'ledger-entry': 'ledger',
      'tenant-ledger': 'ledger',
    }[String(route.name)] ||
    'overview'
  const app = session.apps.find((item) => item.code === route.meta.app)
  document.title = (app ? catalogName(app, locale.value) : t('nav.' + key)) + ' · ICP'
})
</script>
<template>
  <ElConfigProvider :locale="elementLocale">
    <main v-if="problem" class="startup-error">
      <img src="/icp.svg" width="48" alt="ICP" />
      <p role="alert">{{ errorText(problem, t) }}</p>
      <button class="primary" @click="$router.go(0)">{{ t('general.retry') }}</button>
    </main>
    <RouterView v-else />
  </ElConfigProvider>
</template>

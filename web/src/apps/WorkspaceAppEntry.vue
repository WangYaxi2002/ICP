<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ArrowRight, BookOpen, Building2, Gamepad2 } from 'lucide-vue-next'
import { useSession } from '../session'
import { errorText } from '../api'
import { catalogName, launchPermission, type EnterpriseApp } from './catalog'
const props = defineProps<{ appCode: EnterpriseApp }>()
const { t, locale } = useI18n(),
  router = useRouter(),
  session = useSession()
const app = computed(() => session.apps.find((entry) => entry.code === props.appCode))
const appName = computed(() =>
  app.value ? catalogName(app.value, locale.value) : t('nav.' + props.appCode),
)
const busy = ref(''),
  denied = ref(false),
  error = ref<unknown>(null)
async function enter(id: string) {
  busy.value = id
  denied.value = false
  error.value = null
  try {
    await session.switchTenant(id)
    if (
      !app.value ||
      !session.can(launchPermission[props.appCode]) ||
      !session.access?.menus.some((m) => m.route === props.appCode)
    ) {
      denied.value = true
      return
    }
    await router.push({ name: 'tenant-' + props.appCode, params: { tenantId: id } })
  } catch (e) {
    error.value = e
  } finally {
    busy.value = ''
  }
}
</script>
<template>
  <section class="games-entry">
    <div class="entry-art" aria-hidden="true">
      <component :is="appCode === 'games' ? Gamepad2 : BookOpen" :size="48" :stroke-width="1.4" />
    </div>
    <h1>{{ appName }}</h1>
    <p v-if="session.me?.memberships.length">{{ t('shell.pickAppWorkspace', { app: appName }) }}</p>
    <div v-if="session.me?.memberships.length" class="entry-choices">
      <button
        v-for="m in session.me.memberships"
        :key="m.tenantId"
        :disabled="!!busy"
        @click="enter(m.tenantId)"
      >
        <Building2 :size="19" />
        <span>{{ m.tenantName }}</span>
        <ArrowRight :size="16" />
      </button>
    </div>
    <template v-else>
      <p>{{ t('shell.appNeedsWorkspace') }}</p>
      <RouterLink v-if="session.me?.platformAdmin" class="primary" to="/p/tenants">
        {{ t('nav.tenants') }}
        <ArrowRight :size="15" />
      </RouterLink>
    </template>
    <p v-if="denied || error" role="alert" class="notice error">
      {{ denied ? t('shell.appNoAccess') : errorText(error, t) }}
    </p>
  </section>
</template>
<style scoped>
.games-entry {
  max-width: 680px;
  margin: clamp(18px, 6vw, 80px) auto;
  padding: clamp(24px, 5vw, 54px);
  border: 1px solid #dce3ee;
  border-radius: 22px;
  background: white;
}
.entry-art {
  display: grid;
  place-items: center;
  background: #ebeafc;
  width: 78px;
  height: 78px;
  border-radius: 20px;
  color: #5146a8;
}
.games-entry h1 {
  margin: 20px 0 10px;
  font-size: clamp(26px, 4vw, 38px);
}
.games-entry p {
  color: #596780;
  line-height: 1.65;
  overflow-wrap: anywhere;
}
.entry-choices {
  display: grid;
  margin-top: 22px;
  gap: 9px;
}
.entry-choices button {
  background: #f8f9fe;
  border: 1px solid #d8def0;
  border-radius: 10px;
  min-height: 50px;
  padding: 12px 16px;
  text-align: start;
  display: flex;
  align-items: center;
  gap: 12px;
  color: #28304e;
}
.entry-choices button:hover:not(:disabled) {
  background: #eef1ff;
  border-color: #abb5ed;
}
.games-entry .notice {
  color: #9f3838;
  margin-top: 16px;
}
.games-entry .primary {
  margin-top: 20px;
}
.entry-choices span {
  min-width: 0;
  overflow-wrap: anywhere;
  flex: 1;
}
</style>

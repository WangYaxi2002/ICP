<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { BookOpen, Download, LoaderCircle, RefreshCw, Weight } from 'lucide-vue-next'
import { api, ApiError, errorText, getFile } from '../api'
import { catalogName, type Names } from '../apps/catalog'
import { useSession } from '../session'

interface PackageFile extends Names {
  code: 'ledger' | 'weight'
  fileName: string
  sizeBytes: number
}

const props = defineProps<{ tenantId: string }>()
const session = useSession()
const { locale, t } = useI18n()
const files = ref<PackageFile[]>([])
const loading = ref(false)
const pending = ref('')
const error = ref<unknown>()
const retry = ref(0)
const endpoint = computed(() =>
  session.canDownload && session.activeTenantId === props.tenantId
    ? '/tenants/' + encodeURIComponent(props.tenantId) + '/downloads'
    : '',
)
let controller: AbortController

watch(
  [endpoint, retry],
  async ([path], _, onCleanup) => {
    controller = new AbortController()
    const { signal } = controller
    onCleanup(() => controller.abort())
    files.value = []
    pending.value = ''
    error.value = undefined
    if (!path) return
    loading.value = true
    try {
      const result = await api<PackageFile[]>(path, { signal })
      if (!signal.aborted) files.value = result
    } catch (e) {
      if (!signal.aborted) error.value = e
    } finally {
      if (!signal.aborted) loading.value = false
    }
  },
  { immediate: true },
)

function fileSize(bytes: number) {
  const mb = bytes >= 1_000_000
  const amount = bytes / (mb ? 1_000_000 : 1_000)
  return amount.toLocaleString(locale.value, { maximumFractionDigits: 1 }) + (mb ? ' MB' : ' KB')
}

async function download(file: PackageFile) {
  if (!endpoint.value || pending.value) return
  const { signal } = controller
  pending.value = file.code
  try {
    const blob = await getFile(endpoint.value + '/' + encodeURIComponent(file.code), signal)
    if (signal.aborted) return
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = file.fileName
    document.body.append(link)
    link.click()
    link.remove()
    setTimeout(() => URL.revokeObjectURL(link.href), 1000)
  } catch (e) {
    if (!signal.aborted) error.value = e
  } finally {
    if (!signal.aborted) pending.value = ''
  }
}
</script>

<template>
  <header class="page-heading">
    <h1>{{ t('nav.downloads') }}</h1>
    <p>{{ t('downloads.requirements') }}</p>
  </header>
  <p v-if="!endpoint" role="alert" class="notice error">{{ t('errors.FORBIDDEN') }}</p>
  <div v-else-if="error" role="alert" class="notice error">
    {{ error instanceof ApiError && error.status === 404 ? t('downloads.missing') : errorText(error, t) }}
    <button class="text-button" @click="retry++">
      <RefreshCw :size="14" />{{ t('general.retry') }}
    </button>
  </div>
  <div v-else-if="loading || !files.length" class="panel empty-box" role="status">
    <LoaderCircle v-if="loading" class="spin" :size="22" />
    <Download v-else :size="22" />
    <p>{{ t(loading ? 'general.loading' : 'downloads.empty') }}</p>
  </div>
  <div v-else class="panel downloads">
    <article v-for="file in files" :key="file.code">
      <span class="metric-icon" :class="file.code === 'ledger' ? 'purple' : 'teal'">
        <component :is="file.code === 'ledger' ? BookOpen : Weight" :size="22" />
      </span>
      <div>
        <h2>{{ catalogName(file, locale) }}</h2>
        <p class="muted">{{ file.fileName }} · {{ fileSize(file.sizeBytes) }}</p>
      </div>
      <button
        class="primary"
        :data-testid="'download-' + file.code"
        :aria-label="t('downloads.label', { app: catalogName(file, locale) })"
        :aria-busy="pending === file.code"
        :disabled="!!pending"
        @click="download(file)"
      >
        <LoaderCircle v-if="pending === file.code" :size="16" class="spin" />
        <Download v-else :size="16" />{{ t('downloads.action') }}
      </button>
    </article>
  </div>
</template>

<style scoped>
.downloads {
  max-width: 840px;
}
article {
  display: grid;
  grid-template-columns: auto 1fr auto;
  align-items: center;
  gap: 14px;
  padding: 20px;
  overflow-wrap: anywhere;
}
article + article {
  border-top: 1px solid var(--line);
}
.metric-icon {
  width: 44px;
  height: 44px;
  border-radius: 12px;
}
.muted {
  margin-top: 4px;
  font-size: 13px;
}
@media (max-width: 560px) {
  article {
    grid-template-columns: auto 1fr;
    padding: 16px;
  }
  .primary {
    grid-column: 1 / -1;
    min-height: 44px;
  }
}
</style>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { useI18n } from 'vue-i18n'
import {
  ArrowRight,
  UserRound,
  LockKeyhole,
  Eye,
  EyeOff,
  Building2,
  LoaderCircle,
  ShieldCheck,
  Link2,
} from 'lucide-vue-next'
import Brand from '../components/Brand.vue'
import LanguageSelect from '../components/LanguageSelect.vue'
import { api, send, errorText } from '../api'
import { useSession, type Me } from '../session'
import { homePath, localNext } from '../router'
interface Invitation {
  tenantName: string
  roleName: string
  roleNames: string[]
  expiresAt: string
  status: string
  registrationAvailable: boolean
  roles: { name: string; isAdmin: boolean }[]
}
const route = useRoute(),
  router = useRouter(),
  session = useSession(),
  { t, locale } = useI18n()
const username = ref(''),
  password = ref(''),
  visible = ref(false),
  busy = ref(false),
  register = ref(false)
const validation = ref('')
const error = ref<unknown>(null),
  invite = ref<Invitation | null>(null),
  previewError = ref<unknown>(null),
  loading = ref(false)
const token = computed(() => String(route.params.token || ''))
const invited = computed(() => Boolean(token.value))
const usable = computed(() =>
  ['PENDING', 'ACTIVE', 'VALID'].includes(invite.value?.status?.toUpperCase() || ''),
)
let sequence = 0
watch(
  token,
  async (value) => {
    const current = ++sequence
    previewError.value = null
    invite.value = null
    error.value = null
    register.value = false
    if (!value) return
    loading.value = true
    try {
      const result = await api<Invitation>('/invitations/' + encodeURIComponent(value))
      if (sequence === current) invite.value = result
    } catch (e) {
      if (sequence === current) previewError.value = e
    } finally {
      if (sequence === current) loading.value = false
    }
  },
  { immediate: true },
)
const title = computed(() =>
  !invited.value
    ? t('auth.signInTitle')
    : register.value && !session.me
      ? t('auth.createTitle')
      : t('auth.inviteTitle'),
)
function selectRegistration(value: boolean) {
  register.value = value
  error.value = null
  validation.value = ''
}
async function authenticate() {
  if (busy.value) return
  validation.value = ''
  error.value = null
  if (!username.value.trim()) validation.value = 'auth.missingUsername'
  else if (!password.value) validation.value = 'auth.missingPassword'
  else if (
    register.value &&
    (Array.from(password.value).length < 10 || new TextEncoder().encode(password.value).length > 72)
  )
    validation.value = 'errors.INVALID_PASSWORD'
  if (validation.value) return
  busy.value = true
  try {
    const body = register.value
      ? { username: username.value.trim(), password: password.value, token: token.value }
      : { username: username.value.trim(), password: password.value }
    const next = await send<Me>(register.value ? '/auth/register' : '/auth/login', 'POST', body)
    await session.setMe(next)
    password.value = ''
    if (register.value && invite.value) invite.value.registrationAvailable = false
    if (next.mustChangePassword) {
      await router.replace({
        name: 'account',
        query: { next: invited.value ? route.fullPath : localNext(route.query.next) },
      })
      return
    }
    if (!invited.value) await router.replace(localNext(route.query.next))
  } catch (e) {
    error.value = e
  } finally {
    busy.value = false
  }
}
async function accept() {
  if (busy.value) return
  busy.value = true
  error.value = null
  try {
    if (session.me?.mustChangePassword) {
      await router.push({ name: 'account', query: { next: route.fullPath } })
      return
    }
    const next = await send<Me>(
      '/invitations/' + encodeURIComponent(token.value) + '/accept',
      'POST',
    )
    await session.setMe(next)
    await router.replace(next.activeTenantId ? '/t/' + next.activeTenantId + '/overview' : homePath())
  } catch (e) {
    error.value = e
  } finally {
    busy.value = false
  }
}
async function switchAccount() {
  try {
    await session.logout()
    error.value = null
    register.value = false
  } catch (e) {
    error.value = e
  }
}
</script>
<template>
  <div class="auth-page">
    <header class="public-bar">
      <RouterLink to="/" class="public-brand" :aria-label="t('home.top')">
        <Brand />
        <i></i>
        <span>{{ t('general.product') }}</span>
      </RouterLink>
      <LanguageSelect />
    </header>
    <main class="auth-main">
      <section class="auth-card">
        <aside class="auth-art">
          <div class="art-heading">
            <p>{{ t('auth.identity') }}</p>
            <h2>{{ t('general.product') }}</h2>
          </div>
          <img class="core-art" src="../assets/core.svg" alt="" width="540" height="340" />
          <div class="art-footer">
            <ShieldCheck :size="17" />
            <span>{{ t('auth.enterpriseAccess') }}</span>
          </div>
        </aside>
        <div class="auth-content">
          <div v-if="invited" class="auth-symbol">
            <Link2 :size="21" />
          </div>
          <h1>{{ title }}</h1>
          <p class="muted auth-desc">
            {{ invited ? t('auth.inviteDescription') : t('auth.signInDescription') }}
          </p>
          <p
            v-if="!invited && route.query.expired === '1' && !validation && !error"
            role="status"
            class="notice expired"
          >
            {{ t('errors.SESSION_EXPIRED') }}
          </p>
          <div v-if="invited && loading" class="notice">
            <LoaderCircle class="spin" :size="16" />
            {{ t('general.loading') }}
          </div>
          <div v-if="previewError" class="notice error" role="alert">
            {{ errorText(previewError, t) }}
          </div>
          <div v-if="invited && invite" class="invitation-card">
            <Building2 :size="21" />
            <div>
              <strong>{{ invite.tenantName }}</strong>
              <small>
                {{
                  usable
                    ? t('auth.expires', {
                        date: new Intl.DateTimeFormat(locale, {
                          dateStyle: 'medium',
                          timeStyle: 'short',
                        }).format(new Date(invite.expiresAt)),
                      })
                    : t('errors.INVITATION_' + invite.status)
                }}
              </small>
              <small v-if="usable && invite.roles?.length">
                {{
                  t('auth.roleLabel', {
                    roles: invite.roles
                      .map((r) => (r.isAdmin ? t('overview.tenantAdmin') : r.name))
                      .join(locale === 'en-US' ? ', ' : '、'),
                  })
                }}
              </small>
            </div>
          </div>
          <template v-if="!invited || (invite && usable)">
            <template v-if="invited && session.me">
              <p class="signed-in">{{ t('auth.signedInAs', { name: session.me.username }) }}</p>
              <p v-if="error" class="notice error" role="alert">{{ errorText(error, t) }}</p>
              <button
                data-testid="invite-accept"
                class="primary auth-submit"
                :disabled="busy"
                @click="accept"
              >
                {{ t('auth.join') }}
                <ArrowRight :size="17" />
              </button>
              <button class="text-button centered" @click="switchAccount">
                {{ t('auth.otherAccount') }}
              </button>
            </template>
            <template v-else>
              <div v-if="invited && invite?.registrationAvailable" class="mode-tabs">
                <button
                  data-testid="invite-signin"
                  :class="{ selected: !register }"
                  @click="selectRegistration(false)"
                >
                  {{ t('auth.signIn') }}
                </button>
                <button
                  data-testid="invite-register"
                  :class="{ selected: register }"
                  @click="selectRegistration(true)"
                >
                  {{ t('auth.register') }}
                </button>
              </div>
              <form novalidate class="auth-form" @submit.prevent="authenticate">
                <label>
                  {{ t('auth.username') }}
                  <span class="input-wrap">
                    <UserRound :size="17" />
                    <input
                      v-model="username"
                      data-testid="username"
                      name="username"
                      autocomplete="username"
                      autocapitalize="none"
                      spellcheck="false"
                      required
                      :placeholder="t('auth.usernamePlaceholder')"
                    />
                  </span>
                </label>
                <label>
                  {{ t('auth.password') }}
                  <span class="input-wrap">
                    <LockKeyhole :size="17" />
                    <input
                      v-model="password"
                      data-testid="password"
                      name="password"
                      :autocomplete="register ? 'new-password' : 'current-password'"
                      :minlength="register ? 10 : undefined"
                      required
                      :type="visible ? 'text' : 'password'"
                      :placeholder="
                        t(register ? 'auth.newPasswordHint' : 'auth.passwordPlaceholder')
                      "
                    />
                    <button
                      type="button"
                      :aria-label="t(visible ? 'auth.hidePassword' : 'auth.showPassword')"
                      @click="visible = !visible"
                    >
                      <component :is="visible ? EyeOff : Eye" :size="16" />
                    </button>
                  </span>
                </label>
                <p v-if="validation" role="alert" class="notice error">{{ t(validation) }}</p>
                <p v-if="error" role="alert" class="notice error">{{ errorText(error, t) }}</p>
                <button data-testid="auth-submit" class="primary auth-submit" :disabled="busy">
                  <LoaderCircle v-if="busy" class="spin" :size="16" />
                  {{ t(register ? 'auth.register' : 'auth.signIn') }}
                  <ArrowRight v-if="!busy" :size="17" />
                </button>
              </form>
            </template>
          </template>
          <RouterLink v-if="invited && !loading && !usable" class="text-button" to="/login">
            {{ t('auth.back') }}
          </RouterLink>
        </div>
      </section>
    </main>
  </div>
</template>

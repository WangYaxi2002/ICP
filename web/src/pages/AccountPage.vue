<script setup lang="ts">
import { ref } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { Building2, ChevronRight, Eye, EyeOff, LockKeyhole, ShieldCheck } from 'lucide-vue-next'
import { useSession, type Me } from '../session'
import { send, errorText } from '../api'
import { localNext } from '../router'
const session = useSession(),
  { t } = useI18n(),
  router = useRouter(),
  route = useRoute()
const visible = ref(false)
const current = ref(''),
  password = ref(''),
  confirm = ref(''),
  error = ref<unknown>(null),
  success = ref(false),
  busy = ref(false),
  validation = ref('')
async function save() {
  if (busy.value) return
  validation.value = ''
  success.value = false
  error.value = null
  if (!current.value) validation.value = 'account.missingCurrent'
  else if (
    Array.from(password.value).length < 10 ||
    new TextEncoder().encode(password.value).length > 72
  )
    validation.value = 'errors.INVALID_PASSWORD'
  else if (!confirm.value) validation.value = 'account.missingConfirm'
  else if (password.value !== confirm.value) validation.value = 'account.mismatch'
  else if (password.value === current.value) validation.value = 'account.samePassword'
  if (validation.value) return
  busy.value = true
  try {
    const next = await send<Me>('/auth/change-password', 'POST', {
      currentPassword: current.value,
      newPassword: password.value,
    })
    await session.setMe(next)
    current.value = ''
    password.value = ''
    confirm.value = ''
    visible.value = false
    success.value = true
    if (route.query.next) await router.replace(localNext(route.query.next))
  } catch (e) {
    error.value = e
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <section class="page-heading">
    <h1>{{ t('nav.account') }}</h1>
  </section>
  <div class="account-layout">
    <section v-if="session.me" class="panel profile">
      <header>
        <span class="avatar" aria-hidden="true">{{
          Array.from(session.me.displayName || session.me.username)[0]?.toUpperCase()
        }}</span>
        <div>
          <h2>{{ session.me.displayName || session.me.username }}</h2>
          <p v-if="session.me.displayName && session.me.displayName !== session.me.username">
            {{ session.me.username }}
          </p>
        </div>
      </header>
      <div
        v-if="
          !session.me.mustChangePassword &&
          (session.me.platformAdmin || session.me.memberships.length)
        "
        class="profile-links"
      >
        <h3>{{ t('overview.myWorkspace') }}</h3>
        <RouterLink v-if="session.me.platformAdmin" to="/p/overview">
          <ShieldCheck :size="18" /> {{ t('shell.platform') }} <ChevronRight :size="15" />
        </RouterLink>
        <RouterLink
          v-for="m in session.me.memberships"
          :key="m.tenantId"
          :to="'/t/' + m.tenantId + '/overview'"
        >
          <Building2 :size="18" /> {{ m.tenantName }} <ChevronRight :size="15" />
        </RouterLink>
      </div>
    </section>
    <section class="panel account-panel">
      <header>
        <div class="section-icon"><LockKeyhole :size="19" /></div>
        <div>
          <h2>{{ t('account.change') }}</h2>
          <p v-if="session.me?.mustChangePassword">{{ t('account.required') }}</p>
        </div>
        <button
          type="button"
          class="icon-button"
          :title="t(visible ? 'auth.hidePassword' : 'auth.showPassword')"
          :aria-label="t(visible ? 'auth.hidePassword' : 'auth.showPassword')"
          :aria-pressed="visible"
          @click="visible = !visible"
        >
          <component :is="visible ? EyeOff : Eye" :size="18" />
        </button>
      </header>
      <form novalidate class="auth-form" @submit.prevent="save">
        <input
          type="text"
          autocomplete="username"
          :value="session.me?.username"
          name="username"
          hidden
          readonly
        />
        <label>
          {{ t('account.current') }}
          <input
            v-model="current"
            :type="visible ? 'text' : 'password'"
            autocomplete="current-password"
            required
          />
        </label>
        <label>
          {{ t('account.new') }}
          <input
            v-model="password"
            :type="visible ? 'text' : 'password'"
            minlength="10"
            autocomplete="new-password"
            required
            :placeholder="t('auth.newPasswordHint')"
          />
        </label>
        <label>
          {{ t('account.confirm') }}
          <input
            v-model="confirm"
            :type="visible ? 'text' : 'password'"
            autocomplete="new-password"
            required
          />
        </label>
        <p v-if="validation" role="alert" class="notice error">{{ t(validation) }}</p>
        <p v-if="error" role="alert" class="notice error">{{ errorText(error, t) }}</p>
        <p v-if="success" role="status" class="notice good">{{ t('account.updated') }}</p>
        <button class="primary" :disabled="busy">{{ t('general.save') }}</button>
      </form>
    </section>
  </div>
</template>
<style scoped>
.account-layout {
  display: grid;
  grid-template-columns: minmax(235px, 0.73fr) minmax(340px, 1.2fr);
  max-width: 925px;
  align-items: start;
  gap: 22px;
}
.account-layout > section {
  min-width: 0;
  overflow-wrap: anywhere;
}
.profile header {
  border-radius: 12px;
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 24px 22px;
  background: linear-gradient(120deg, #edf0ff, #f9fbff);
}
.profile:has(.profile-links) header {
  border-radius: 12px 12px 0 0;
}
.profile .avatar {
  width: 48px;
  height: 48px;
  color: white;
  background: linear-gradient(135deg, #7980ed, #484db6);
  font-size: 21px;
  border-radius: 15px;
}
.profile p {
  margin-top: 3px;
  color: var(--muted);
  font-size: 13px;
}
.profile-links {
  padding: 18px 12px 12px;
}
.profile-links h3 {
  font-size: 13px;
  font-weight: 500;
  color: var(--muted);
  margin: 0 10px 6px;
}
.profile-links a {
  display: flex;
  align-items: center;
  min-height: 44px;
  padding: 10px;
  border-radius: 8px;
  gap: 10px;
  font-size: 14px;
}
.profile-links a:hover {
  background: #f3f5fd;
}
.profile-links svg {
  flex: none;
  color: var(--accent);
}
.profile-links svg:last-child {
  margin-left: auto;
  color: var(--muted);
}
.account-panel .icon-button {
  margin-left: auto;
  color: var(--muted);
}
.account-panel .section-icon {
  flex: none;
}
@media (max-width: 900px) {
  .account-layout {
    grid-template-columns: 1fr;
    max-width: 550px;
    gap: 15px;
  }
  .profile header {
    padding: 16px 20px;
  }
  .profile-links {
    max-height: 172px;
    overflow: auto;
  }
}
</style>

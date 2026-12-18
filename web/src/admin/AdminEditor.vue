<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElDialog } from 'element-plus'
import 'element-plus/es/components/dialog/style/css'
import { Check, Copy, Eye, EyeOff, KeyRound, Link2, LoaderCircle, X } from 'lucide-vue-next'
import LanguageSelect from '../components/LanguageSelect.vue'
import { api, ApiError, errorText, send } from '../api'
import MemberAppFields from './MemberAppFields.vue'
import {
  endpoint,
  localizedName,
  rowKey,
  supportedRoutes,
  type Action,
  type AdminRecord,
  type MemberAppOption,
  type RoleOption,
  type Section,
} from './model'

const props = defineProps<{
  section: Section
  action: Action
  record: AdminRecord
  tenantId?: string
  records: AdminRecord[]
  roleOptions: RoleOption[]
  permissions: string[]
  enterpriseAdmin: boolean
}>()
const emit = defineEmits<{ close: []; changed: []; stale: [] }>()
const { t, locale } = useI18n()
const { record: row } = props
const base = endpoint(props.section, props.tenantId)
const recordUrl = base + '/' + encodeURIComponent(rowKey(row))
const form = reactive({
  username: '',
  displayName: '',
  appPermissionCodes: [...(row.appPermissionCodes || [])],
  name: row.name || '',
  code: row.code || '',
  nameZh: row.nameZh || '',
  nameEn: row.nameEn || '',
  description: row.description || '',
  enabled: row.enabled ?? true,
  permissionCodes: [...(row.permissionCodes || [])],
  roleIds: [...(row.roleIds || [])],
  parentId: row.parentId || '',
  route: row.route === 'invitations' ? 'invites' : row.route || '',
  permissionCode: row.permissionCode || '',
  sortOrder: row.sortOrder ?? 0,
  password: '',
})
const creatingMember = computed(() => props.section === 'members' && props.action === 'create')
const canEditApps = computed(
  () =>
    props.section === 'members' &&
    props.enterpriseAdmin &&
    props.permissions.includes('icp:member:manage'),
)
const appOptions = ref<MemberAppOption[]>([])
const customApps = ref(props.action === 'create' || row.appsExplicit === true)
const rolesChanged = computed(() => !sameCodes(form.roleIds, row.roleIds || []))
const appsChanged = computed(
  () =>
    customApps.value &&
    (row.appsExplicit !== true ||
      !sameCodes(form.appPermissionCodes, row.appPermissionCodes || [])),
)
function sameCodes(a: string[], b: string[]) {
  const existing = new Set(b)
  return a.length === b.length && a.every((code) => existing.has(code))
}
function setCustom(value: boolean) {
  customApps.value = value
  if (!value) form.appPermissionCodes = [...(row.appPermissionCodes || [])]
}
function grantCodes() {
  const allowed = new Set(
    appOptions.value.flatMap((app) => app.permissions.map((item) => item.code)),
  )
  return form.appPermissionCodes.filter((code) => allowed.has(code))
}
const existingAccount = computed(
  () =>
    creatingMember.value &&
    requestError.value instanceof ApiError &&
    requestError.value.code === 'USERNAME_TAKEN',
)
const showTemporaryPassword = ref(false)
const pending = ref(false)
const loading = ref(false)
const requestError = ref<unknown>()
const optionsError = ref<unknown>()
const validation = ref('')
const permissionOptions = ref<AdminRecord[]>([])
const inviteLink = ref('')
const copyState = ref<'idle' | 'copied' | 'manual'>('idle')
const linkInput = ref<HTMLInputElement>()
const editing = computed(() => props.action === 'create' || props.action === 'edit')
const title = computed(() => {
  if (inviteLink.value) return t('admin.feedback.inviteReady')
  if (editing.value) return t('admin.' + props.action + '.' + props.section)
  return t(
    'admin.actions.' +
      (props.action === 'toggle' ? (row.enabled ? 'disable' : 'enable') : props.action),
  )
})
const displayName = computed(
  () => row.displayName || row.username || localizedName(row, locale.value),
)
const roles = computed(() => {
  const available = new Map(props.roleOptions.map((role) => [role.id, { ...role, locked: false }]))
  for (const role of row.roles || []) {
    if (!available.has(role.id)) available.set(role.id, { ...role, locked: true })
  }
  return [...available.values()]
})
const parentOptions = computed(() => {
  const descendants = new Set<string>()
  function visit(id: string) {
    if (descendants.has(id)) return
    descendants.add(id)
    props.records
      .filter((item) => item.parentId === id && item.id)
      .forEach((item) => visit(item.id!))
  }
  if (row.id) visit(row.id)
  return props.records.filter((item) => item.id && !descendants.has(item.id) && !item.route)
})
const showsPermissions = computed(
  () => editing.value && ['tenants', 'roles'].includes(props.section),
)
const needsCatalog = computed(
  () => showsPermissions.value || (editing.value && props.section === 'menus'),
)

async function loadOptions() {
  if (!needsCatalog.value && !canEditApps.value) return
  loading.value = true
  optionsError.value = undefined
  try {
    if (canEditApps.value) {
      appOptions.value = await api<MemberAppOption[]>(
        '/tenants/' + encodeURIComponent(props.tenantId!) + '/member-app-options',
      )
      return
    }
    const url =
      props.section === 'roles'
        ? '/tenants/' + encodeURIComponent(props.tenantId!) + '/permissions'
        : '/platform/permissions'
    const options = await api<AdminRecord[]>(url)
    permissionOptions.value =
      props.section === 'roles'
        ? options.filter((item) => props.permissions.includes(item.code || ''))
        : options
    if (props.action === 'create' && props.section === 'tenants')
      form.permissionCodes = optionCodes().filter((code) => code !== 'icp:file:download')
  } catch (e) {
    optionsError.value = e
  } finally {
    loading.value = false
  }
}
onMounted(loadOptions)

function optionCodes(): string[] {
  return permissionOptions.value.flatMap((item) => (item.code ? [item.code] : []))
}
function setAll() {
  const codes = optionCodes()
  form.permissionCodes = codes.every((code) => form.permissionCodes.includes(code)) ? [] : codes
}
function validate(): string {
  if (creatingMember.value) {
    if (!form.username.trim()) return 'required'
    if (!/^[\p{L}\p{N}._@-]{1,64}$/u.test(form.username.trim())) return 'usernameFormat'
  }
  if (
    (props.action === 'reset' || creatingMember.value) &&
    ([...form.password].length < 10 || new TextEncoder().encode(form.password).length > 72)
  )
    return 'passwordLength'
  if (!editing.value) return ''
  if (['roles', 'tenants'].includes(props.section) && !form.name.trim()) return 'required'
  if (
    ['menus', 'permissions'].includes(props.section) &&
    (!form.nameZh.trim() || !form.nameEn.trim())
  )
    return 'noMenuTranslation'
  if (
    props.action === 'create' &&
    ['tenants', 'permissions'].includes(props.section) &&
    !form.code.trim()
  )
    return 'required'
  if (
    props.action === 'create' &&
    props.section === 'tenants' &&
    !/^[a-z0-9][a-z0-9_-]*$/i.test(form.code.trim())
  )
    return 'tenantCode'
  if (
    props.action === 'create' &&
    props.section === 'permissions' &&
    !/^[a-z][a-z0-9_-]*:[a-z][a-z0-9_-]*:[a-z][a-z0-9_-]*$/.test(form.code.trim())
  )
    return 'permissionFormat'
  if (props.section === 'menus' && form.route && !form.permissionCode) return 'menuPermission'
  if (props.section === 'menus' && !Number.isInteger(form.sortOrder)) return 'menuOrder'
  if (props.section === 'invites' && !form.roleIds.length) return 'emptyRoles'
  return ''
}

function writeRequest(): { url: string; method: string; body?: unknown } {
  const method = props.action === 'create' ? 'POST' : 'PUT'
  const url = props.action === 'create' ? base : recordUrl
  if (props.action === 'delete' || props.action === 'revoke')
    return { url: recordUrl, method: 'DELETE' }
  if (props.action === 'adminInvite')
    return { url: recordUrl + '/admin-invitations', method: 'POST' }
  if (props.action === 'toggle')
    return { url: recordUrl, method: 'PUT', body: { enabled: !row.enabled } }
  if (props.action === 'reset')
    return { url: recordUrl + '/reset-password', method: 'POST', body: { password: form.password } }
  switch (props.section) {
    case 'tenants':
      return {
        url,
        method,
        body: {
          name: form.name.trim(),
          permissionCodes: form.permissionCodes,
          ...(props.action === 'create' ? { code: form.code.trim() } : { enabled: form.enabled }),
        },
      }
    case 'permissions':
      return {
        url,
        method,
        body: {
          nameZh: form.nameZh.trim(),
          nameEn: form.nameEn.trim(),
          description: form.description.trim(),
          ...(props.action === 'create' ? { code: form.code.trim() } : {}),
        },
      }
    case 'menus':
      return {
        url,
        method,
        body: {
          nameZh: form.nameZh.trim(),
          nameEn: form.nameEn.trim(),
          parentId: form.parentId || null,
          route: form.route || null,
          permissionCode: form.permissionCode || null,
          sortOrder: form.sortOrder,
          enabled: form.enabled,
        },
      }
    case 'roles':
      return {
        url,
        method,
        body: {
          name: form.name.trim(),
          description: form.description.trim(),
          permissionCodes: form.permissionCodes,
        },
      }
    case 'members':
      if (creatingMember.value)
        return {
          url,
          method,
          body: {
            username: form.username.trim(),
            displayName: form.displayName.trim() || undefined,
            temporaryPassword: form.password,
            roleIds: form.roleIds,
            appPermissionCodes: grantCodes(),
          },
        }
      return {
        url,
        method,
        body: {
          ...(form.enabled !== row.enabled ? { enabled: form.enabled } : {}),
          ...(rolesChanged.value ? { roleIds: form.roleIds } : {}),
          ...(canEditApps.value && appsChanged.value ? { appPermissionCodes: grantCodes() } : {}),
        },
      }
    case 'invites':
      return { url, method: 'POST', body: { roleIds: form.roleIds } }
    default:
      throw new Error('Unsupported action')
  }
}
async function submit() {
  if (pending.value || loading.value || optionsError.value) return
  validation.value = validate()
  if (validation.value) return
  pending.value = true
  requestError.value = undefined
  try {
    const request = writeRequest()
    if (
      props.section === 'members' &&
      props.action === 'edit' &&
      Object.keys(request.body as object).length === 0
    ) {
      emit('close')
      return
    }
    if (props.section === 'members' && props.action === 'edit') {
      request.body = {
        ...(request.body as object),
        expected: {
          enabled: row.enabled,
          roleIds: row.roleIds,
          appsExplicit: row.appsExplicit,
          appPermissionCodes: row.appPermissionCodes,
        },
      }
    }
    const result = await send<{ inviteToken?: string } | undefined>(
      request.url,
      request.method,
      request.body,
    )
    if (result?.inviteToken)
      inviteLink.value =
        window.location.origin + '/invite/' + encodeURIComponent(result.inviteToken)
    form.password = ''
    emit('changed')
    if (!inviteLink.value) emit('close')
  } catch (e) {
    if (e instanceof ApiError && e.code === 'MEMBER_CHANGED') {
      emit('stale')
      return
    }
    requestError.value = e
  } finally {
    pending.value = false
  }
}
async function copy() {
  try {
    await navigator.clipboard.writeText(inviteLink.value)
    copyState.value = 'copied'
  } catch {
    copyState.value = 'manual'
    linkInput.value?.focus()
    linkInput.value?.select()
  }
}
function close() {
  if (!pending.value) emit('close')
}
</script>

<template>
  <ElDialog
    :model-value="true"
    append-to-body
    align-center
    :show-close="false"
    :close-on-click-modal="false"
    :before-close="close"
    class="icp-admin-dialog"
    :aria-label="title"
  >
    <template #header>
      <div class="ad-dialog-head">
        <h2>{{ title }}</h2>
        <LanguageSelect />
        <button
          type="button"
          class="ad-icon"
          :aria-label="t('admin.actions.close')"
          :disabled="pending"
          @click="close"
        >
          <X :size="18" />
        </button>
      </div>
    </template>

    <div v-if="inviteLink" class="ad-invite-result">
      <div class="ad-link-icon"><Link2 :size="22" /></div>
      <p>{{ t('admin.feedback.inviteDelivery') }}</p>
      <label class="ad-field">
        {{ t('admin.feedback.inviteLink') }}
        <input
          ref="linkInput"
          data-testid="admin-invite-link"
          :value="inviteLink"
          readonly
          @focus="linkInput?.select()"
        />
      </label>
      <p v-if="copyState === 'manual'" role="status">{{ t('admin.feedback.copyManual') }}</p>
    </div>
    <div v-else-if="loading" class="ad-busy" role="status">
      <LoaderCircle class="ad-spin" :size="18" />
      {{ t('admin.feedback.loading') }}
    </div>
    <div v-else-if="optionsError" class="ad-error" role="alert">
      {{ errorText(optionsError, t) }}
      <button type="button" @click="loadOptions">{{ t('admin.actions.retry') }}</button>
    </div>
    <form v-else id="icp-admin-editor" class="ad-fields" novalidate @submit.prevent="submit">
      <template v-if="editing">
        <label v-if="section === 'tenants' || section === 'roles'" class="ad-field">
          {{ t('admin.labels.name') }} *
          <input
            v-model="form.name"
            data-testid="admin-field-name"
            required
            :maxlength="section === 'tenants' ? 150 : 100"
            autocomplete="off"
          />
        </label>
        <label v-if="section === 'tenants' || section === 'permissions'" class="ad-field">
          {{ t('admin.labels.code') }} *
          <input
            v-model="form.code"
            data-testid="admin-field-code"
            :disabled="action === 'edit'"
            required
            :maxlength="section === 'tenants' ? 64 : 150"
            spellcheck="false"
            autocomplete="off"
          />
          <small v-if="action === 'create'">{{
            t(
              section === 'tenants'
                ? 'admin.feedback.tenantCode'
                : 'admin.feedback.permissionFormat',
            )
          }}</small>
        </label>
        <div v-if="section === 'menus' || section === 'permissions'" class="ad-field-pair">
          <label class="ad-field">
            {{ t('admin.labels.nameZh') }} *
            <input
              v-model="form.nameZh"
              data-testid="admin-field-nameZh"
              required
              maxlength="100"
              lang="zh-CN"
            />
          </label>
          <label class="ad-field">
            {{ t('admin.labels.nameEn') }} *
            <input
              v-model="form.nameEn"
              data-testid="admin-field-nameEn"
              required
              maxlength="100"
              lang="en"
            />
          </label>
        </div>
        <label v-if="section === 'permissions' || section === 'roles'" class="ad-field">
          {{ t('admin.labels.description') }}
          <textarea
            v-model="form.description"
            rows="2"
            maxlength="1024"
            :placeholder="t('admin.labels.optional')"
          ></textarea>
        </label>
        <div v-if="section === 'menus'" class="ad-field-pair">
          <label class="ad-field">
            {{ t('admin.labels.parentId') }}
            <select v-model="form.parentId">
              <option value="">{{ t('admin.labels.topLevel') }}</option>
              <option v-for="item in parentOptions" :key="item.id" :value="item.id">
                {{ localizedName(item, locale) }}
              </option>
            </select>
          </label>
          <label class="ad-field">
            {{ t('admin.labels.route') }}
            <select v-model="form.route">
              <option value="">{{ t('admin.labels.menuGroup') }}</option>
              <option v-for="route in supportedRoutes" :key="route" :value="route">
                {{ t('admin.sections.' + route) }}
              </option>
            </select>
          </label>
          <label class="ad-field">
            {{ t('admin.labels.permissionCode') }}
            <select v-model="form.permissionCode">
              <option value="">{{ t('admin.labels.notRequired') }}</option>
              <option v-for="item in permissionOptions" :key="item.code" :value="item.code">
                {{ localizedName(item, locale) }}
              </option>
            </select>
          </label>
          <label class="ad-field">
            {{ t('admin.labels.sortOrder') }}
            <input v-model.number="form.sortOrder" type="number" step="1" required />
          </label>
        </div>
        <template v-if="creatingMember">
          <div class="ad-field-pair">
            <label class="ad-field"
              >{{ t('admin.memberApps.username') }} *
              <input
                v-model="form.username"
                data-testid="member-username"
                autocomplete="off"
                required
                maxlength="64"
              />
            </label>
            <label class="ad-field"
              >{{ t('admin.memberApps.displayName') }}
              <input
                v-model="form.displayName"
                data-testid="member-display-name"
                autocomplete="off"
                maxlength="100"
                :placeholder="t('admin.labels.optional')"
              />
            </label>
          </div>
          <label class="ad-field">
            {{ t('admin.labels.password') }} *
            <span class="member-password">
              <input
                v-model="form.password"
                data-testid="member-temp-password"
                :type="showTemporaryPassword ? 'text' : 'password'"
                autocomplete="new-password"
                required
              />
              <button
                type="button"
                class="ad-icon"
                :aria-label="t(showTemporaryPassword ? 'auth.hidePassword' : 'auth.showPassword')"
                :aria-pressed="showTemporaryPassword"
                @click="showTemporaryPassword = !showTemporaryPassword"
              >
                <component :is="showTemporaryPassword ? EyeOff : Eye" :size="16" />
              </button>
            </span>
            <small>{{ t('admin.labels.passwordHint') }}</small>
          </label>
        </template>
        <p v-else-if="section === 'members'" class="ad-member-tag">
          {{ displayName }}
          <span>{{ row.username }}</span>
        </p>
        <label
          v-if="
            (section === 'members' && action === 'edit') ||
            section === 'menus' ||
            (section === 'tenants' && action === 'edit')
          "
          class="ad-field"
        >
          {{ t('admin.labels.status') }}
          <select v-model="form.enabled" data-testid="admin-field-enabled">
            <option :value="true">{{ t('admin.labels.enabled') }}</option>
            <option :value="false">{{ t('admin.labels.disabled') }}</option>
          </select>
        </label>
        <fieldset v-if="showsPermissions" class="ad-options">
          <legend>
            {{
              t(section === 'tenants' ? 'admin.labels.features' : 'admin.labels.permissionCodes')
            }}
          </legend>
          <div class="ad-options-top">
            <small>
              {{
                t(
                  section === 'tenants'
                    ? 'admin.labels.featuresHint'
                    : 'admin.labels.permissionsHint',
                )
              }}
            </small>
            <button v-if="permissionOptions.length" type="button" @click="setAll">
              {{
                t(
                  optionCodes().every((code) => form.permissionCodes.includes(code))
                    ? 'admin.labels.clearAll'
                    : 'admin.labels.selectAll',
                )
              }}
            </button>
          </div>
          <div class="ad-check-list" v-if="permissionOptions.length">
            <label v-for="option in permissionOptions" :key="option.code" class="ad-check">
              <input v-model="form.permissionCodes" type="checkbox" :value="option.code" />
              <span>
                {{ localizedName(option, locale) }}
                <small>{{ option.code }}</small>
              </span>
            </label>
          </div>
          <small v-else>{{ t('admin.labels.noOptions') }}</small>
        </fieldset>
        <fieldset v-if="section === 'invites' || section === 'members'" class="ad-options">
          <legend>{{ t('admin.labels.roles') }}</legend>
          <div v-if="roles.length" class="ad-check-list">
            <label v-for="role in roles" :key="role.id" class="ad-check">
              <input
                v-model="form.roleIds"
                type="checkbox"
                :value="role.id"
                :disabled="role.locked"
              />
              <span>
                {{ role.isAdmin ? t('admin.labels.tenantAdmin') : role.name }}
                <small v-if="role.locked">{{ t('admin.labels.disabledRole') }}</small>
              </span>
            </label>
          </div>
          <small v-else>{{ t('admin.labels.noOptions') }}</small>
        </fieldset>
        <MemberAppFields
          v-if="canEditApps"
          v-model="form.appPermissionCodes"
          :options="appOptions"
          :custom="customApps"
          :can-switch-mode="!creatingMember && row.appsExplicit !== true"
          @update:custom="setCustom"
        />
        <small v-if="section === 'invites'" class="ad-hint">
          {{ t('admin.labels.inviteHint') }}
        </small>
      </template>
      <label v-else-if="action === 'reset'" class="ad-field">
        {{ t('admin.labels.password') }} *
        <input v-model="form.password" type="password" autocomplete="new-password" required />
        <small>{{ t('admin.labels.passwordHint') }}</small>
      </label>
      <p v-else class="ad-confirm-text">
        {{
          t(
            'admin.feedback.' +
              (action === 'toggle' ? (row.enabled ? 'disable' : 'enable') : action),
            { name: displayName },
          )
        }}
      </p>
      <div v-if="validation || requestError" class="ad-error" role="alert">
        {{
          validation
            ? t('admin.feedback.' + validation)
            : existingAccount
              ? t('admin.feedback.existingMemberAccount')
              : errorText(requestError, t)
        }}
        <RouterLink
          v-if="!validation && existingAccount && permissions.includes('icp:member:invite')"
          class="ad-invite-existing"
          :to="{ name: 'tenant-admin', params: { tenantId, section: 'invites' } }"
        >
          {{ t('admin.create.invites') }}
        </RouterLink>
      </div>
    </form>

    <template #footer>
      <div class="ad-dialog-foot">
        <template v-if="inviteLink">
          <button class="ad-btn" type="button" @click="close">{{ t('admin.actions.done') }}</button>
          <button class="ad-btn ad-primary" type="button" @click="copy">
            <Check v-if="copyState === 'copied'" :size="16" />
            <Copy v-else :size="16" />
            {{ t(copyState === 'copied' ? 'admin.actions.copied' : 'admin.actions.copy') }}
          </button>
        </template>
        <template v-else>
          <button class="ad-btn" type="button" :disabled="pending" @click="close">
            {{ t('admin.actions.cancel') }}
          </button>
          <button
            form="icp-admin-editor"
            data-testid="admin-save"
            class="ad-btn"
            :class="
              action === 'delete' || action === 'revoke' || (action === 'toggle' && row.enabled)
                ? 'ad-danger'
                : 'ad-primary'
            "
            type="submit"
            :disabled="pending || loading || !!optionsError"
          >
            <LoaderCircle v-if="pending" class="ad-spin" :size="16" />
            <KeyRound
              v-else-if="action === 'adminInvite' || (section === 'invites' && action === 'create')"
              :size="15"
            />
            {{
              t(
                'admin.actions.' +
                  (action === 'create'
                    ? section === 'invites'
                      ? 'generate'
                      : 'create'
                    : action === 'edit'
                      ? 'save'
                      : 'confirm'),
              )
            }}
          </button>
        </template>
      </div>
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import {
  Building2,
  ArrowRight,
  Languages,
  ChevronDown,
  Check,
  ChevronRight,
  UserRound,
  LockKeyhole,
  Eye,
  EyeOff,
  Server,
  RefreshCw,
  LogOut,
  X,
  ShieldAlert,
  LoaderCircle,
  CloudOff,
} from 'lucide-vue-next'
import Business from 'icp-business'
import hero from 'icp-hero'
import { useMobileSession } from '../../../shared/session'
import { native } from '../../../shared/api'
import { ledger, product, locale, tr, toggleLanguage, problem } from '../../../shared/i18n'
const {
  me,
  stage,
  busy,
  error,
  writable,
  refresh,
  sheet,
  account,
  secret,
  replacement,
  repeat,
  initial,
  configuring,
  address,
  draft,
  current,
  label,
  submit,
  switchTenant,
  reload,
  logout,
  saveServer,
} = useMobileSession()
const reveal = ref(false)
watch(stage, () => {
  reveal.value = false
})
function cancelServer() {
  configuring.value = false
  error.value = undefined
}
const locationHost = () => window.location.host
function editServer() {
  stage.value = 'login'
  draft.value = address.value
  configuring.value = true
  secret.value = ''
  reveal.value = false
  error.value = undefined
}
</script>
<template>
  <view class="icp-main">
    <view v-if="stage === 'login' || stage === 'password'" class="icp-sign">
      <view class="icp-top">
        <button
          v-if="stage === 'password'"
          class="icp-text"
          data-testid="signout"
          :disabled="busy"
          @click="logout"
        >
          <LogOut :size="16" />{{ tr('退出登录', 'Sign out') }}
        </button>
        <button
          v-else-if="native && !configuring"
          class="icp-text icp-host"
          data-testid="server"
          :disabled="busy"
          @click="editServer"
        >
          <Server :size="16" /><text>{{ address.replace(/^https?:\/\//, '') }}</text>
        </button>
        <view v-else class="icp-wordmark"><span class="icp-mark"></span>ICP</view>
        <button class="icp-text" data-testid="locale" @click="toggleLanguage">
          <Languages :size="17" />{{ tr('English', '简体中文') }}
        </button>
      </view>
      <view class="icp-sign-body">
        <img class="icp-hero" :src="hero" alt="" />
        <view class="icp-heading">{{ product() }}</view>
        <view class="icp-sub">{{
          configuring
            ? tr('连接你的 ICP 服务器', 'Connect to your ICP server')
            : stage === 'password'
              ? tr('首次登录，请更新临时密码', 'Choose a new password to continue')
              : tr('使用 ICP 账号登录', 'Sign in with your ICP account')
        }}</view>
        <view v-if="configuring" class="icp-fields">
          <text class="icp-caption">{{ tr('服务器地址', 'Server address') }}</text>
          <view class="icp-input">
            <Server :size="19" />
            <input
              v-model="draft"
              placeholder="https://icp.example.com"
              confirm-type="done"
              data-testid="server-address"
              :maxlength="256"
              @confirm="saveServer"
            />
          </view>
          <text class="icp-hint">{{
            draft.trim().startsWith('http://')
              ? tr(
                  'HTTP 连接未加密，仅限可信局域网调试。',
                  'HTTP is unencrypted. Use only on a trusted test network.',
                )
              : tr(
                  '填写管理员提供的 ICP 站点地址，两款应用可使用同一地址。',
                  'Use the ICP address from your administrator for both apps.',
                )
          }}</text>
          <text v-if="error" role="alert" class="icp-error">{{ problem(error) }}</text>
          <button
            class="icp-submit"
            :disabled="busy || !draft.trim()"
            data-testid="connect"
            @click="saveServer"
          >
            {{ tr('连接服务器', 'Connect')
            }}<LoaderCircle v-if="busy" class="icp-spin" :size="18" /><ArrowRight
              v-else
              :size="18"
            />
          </button>
          <button v-if="address" class="icp-text icp-center" @click="cancelServer">
            {{ tr('取消', 'Cancel') }}
          </button>
        </view>
        <view v-else class="icp-fields">
          <view v-if="stage === 'login'" class="icp-input">
            <UserRound :size="19" />
            <input
              v-model="account"
              data-testid="username"
              :placeholder="tr('用户名', 'Username')"
              :maxlength="64"
              confirm-type="next"
            />
          </view>
          <view class="icp-input">
            <LockKeyhole :size="19" />
            <input
              v-model="secret"
              data-testid="password"
              :password="!reveal"
              :placeholder="
                stage === 'password' ? tr('临时密码', 'Temporary password') : tr('密码', 'Password')
              "
              :maxlength="128"
              confirm-type="done"
              @confirm="stage === 'login' && submit()"
            />
            <button
              class="icp-circle"
              :aria-label="
                reveal ? tr('隐藏密码', 'Hide password') : tr('显示密码', 'Show password')
              "
              @click="reveal = !reveal"
            >
              <EyeOff v-if="reveal" :size="18" /><Eye v-else :size="18" />
            </button>
          </view>
          <template v-if="stage === 'password'">
            <view class="icp-input"
              ><LockKeyhole :size="19" /><input
                v-model="replacement"
                data-testid="new-password"
                :password="!reveal"
                :placeholder="tr('新密码，至少 10 个字符', 'New password, 10+ characters')"
                :maxlength="128"
            /></view>
            <view class="icp-input"
              ><Check :size="19" /><input
                v-model="repeat"
                data-testid="repeat-password"
                :password="!reveal"
                :placeholder="tr('确认新密码', 'Confirm password')"
                :maxlength="128"
                @confirm="submit"
            /></view>
          </template>
          <text v-if="error" role="alert" data-testid="login-error" class="icp-error">{{
            problem(error)
          }}</text>
          <button class="icp-submit" :disabled="busy" data-testid="auth-submit" @click="submit">
            {{ stage === 'password' ? tr('更新密码', 'Change password') : tr('登录', 'Sign in')
            }}<LoaderCircle v-if="busy" class="icp-spin" :size="19" /><ArrowRight
              v-else
              :size="19"
            />
          </button>
        </view>
      </view>
    </view>
    <view v-else-if="stage === 'loading'" class="icp-state"
      ><LoaderCircle class="icp-spin" :size="30"
    /></view>
    <template v-else>
      <view v-if="me" class="icp-bar">
        <button data-testid="workspace" class="icp-company" @click="sheet = 'workspace'">
          <Building2 :size="17" /><text>{{ label }}</text
          ><ChevronDown :size="16" />
        </button>
        <button
          class="icp-circle"
          data-testid="reload"
          :disabled="busy"
          :aria-label="tr('刷新', 'Refresh')"
          @click="reload(true)"
        >
          <RefreshCw :size="17" :class="{ 'icp-spin': busy }" />
        </button>
        <button
          class="icp-user"
          data-testid="account-menu"
          :aria-label="tr('我的账号', 'My account')"
          @click="sheet = 'account'"
        >
          {{ initial }}
        </button>
      </view>
      <view v-if="stage === 'ready' && me">
        <view v-if="error" class="icp-error icp-network">{{ problem(error) }}</view>
        <Business
          :key="me.id + ':' + me.activeTenantId"
          :tenant-id="me.activeTenantId || ''"
          :writable="writable"
          :refresh="refresh"
        />
      </view>
      <view v-else-if="stage === 'choose'" class="icp-state">
        <view class="icp-heading">{{ tr('选择企业', 'Choose a workspace') }}</view>
      </view>
      <view
        v-else
        class="icp-state"
        :data-testid="stage === 'denied' ? 'access-denied' : 'server-error'"
      >
        <ShieldAlert v-if="stage === 'denied'" :size="42" /><CloudOff v-else :size="42" />
        <view class="icp-heading">{{
          stage === 'denied'
            ? tr('暂时无法使用', 'Access unavailable')
            : tr('连接失败', 'Connection failed')
        }}</view>
        <text class="icp-sub">{{
          stage === 'denied'
            ? tr(
                '请切换企业，或联系管理员开通应用权限。',
                'Switch workspaces or ask your administrator for access.',
              )
            : problem(error)
        }}</text>
        <button
          v-if="me && me.memberships.length > 1"
          class="icp-submit"
          @click="sheet = 'workspace'"
        >
          {{ tr('切换企业', 'Switch workspace') }}
        </button>
        <button class="icp-text" :disabled="busy" @click="reload()">
          <RefreshCw :size="16" />{{ tr('重新加载', 'Retry') }}
        </button>
        <button v-if="!me && native" class="icp-text" @click="editServer">
          {{ tr('更换服务器', 'Change server') }}
        </button>
      </view>
      <view v-if="me && (sheet || stage === 'choose')" class="icp-overlay" @click.self="sheet = ''">
        <view class="icp-card" role="dialog" aria-modal="true">
          <button
            v-if="stage !== 'choose'"
            class="icp-circle icp-x"
            :aria-label="tr('关闭', 'Close')"
            @click="sheet = ''"
          >
            <X :size="20" />
          </button>
          <template v-if="sheet === 'account'">
            <view class="icp-name">{{ me.displayName || me.username }}</view>
            <view class="icp-detail">{{ me.username }} · {{ address || locationHost() }}</view>
            <button class="icp-row" data-testid="locale" @click="toggleLanguage">
              <Languages :size="19" />{{ tr('切换为英文', 'Switch to Chinese')
              }}<ChevronRight :size="17" />
            </button>
            <button v-if="me.memberships.length" class="icp-row" @click="sheet = 'workspace'">
              <Building2 :size="19" />{{ tr('切换企业', 'Switch workspace')
              }}<ChevronRight :size="17" />
            </button>
          </template>
          <template v-else>
            <view class="icp-name">{{ tr('选择企业', 'Choose a workspace') }}</view>
            <button
              v-for="m in me.memberships"
              :key="m.tenantId"
              :data-testid="'tenant-' + m.tenantId"
              class="icp-row"
              :disabled="busy"
              @click="switchTenant(m.tenantId)"
            >
              <Building2 :size="18" />{{ m.tenantName
              }}<Check v-if="m.tenantId === current?.tenantId" :size="17" />
            </button>
            <text v-if="!me.memberships.length" class="icp-detail">{{
              tr('尚未加入任何企业。', 'You have no enterprise memberships.')
            }}</text>
          </template>
          <button class="icp-row icp-exit" data-testid="signout" :disabled="busy" @click="logout">
            <LogOut :size="18" />{{ tr('退出登录', 'Sign out') }}
          </button>
        </view>
      </view>
    </template>
  </view>
</template>

import { createRouter, createWebHistory, type RouteLocationNormalized } from 'vue-router'
import { useSession } from './session'
import AuthPage from './pages/AuthPage.vue'
const ShellPage = () => import('./pages/ShellPage.vue')
const AccountPage = () => import('./pages/AccountPage.vue')
const OverviewPage = () => import('./pages/OverviewPage.vue')
const admin = () => import('./admin/AdminPage.vue')
const sections = 'tenants|accounts|menus|permissions|audit'
export const router = createRouter({
  history: createWebHistory(),
  scrollBehavior(to, from, savedPosition) {
    if (savedPosition) return savedPosition
    if (to.name === 'home' && to.hash) {
      const section = document.getElementById(to.hash.slice(1))
      if (section) {
        const smooth = window.matchMedia('(prefers-reduced-motion: no-preference)').matches
        return {
          el: section,
          top: parseFloat(getComputedStyle(section).scrollMarginTop),
          behavior: smooth ? 'smooth' : 'auto',
        }
      }
    }
    if (to.path !== from.path || (to.name === 'tenant-games' && to.query.room !== from.query.room))
      return { top: 0 }
  },
  routes: [
    { path: '/', name: 'home', component: () => import('./pages/HomePage.vue') },
    { path: '/login', component: AuthPage, name: 'login' },
    { path: '/invite/:token', component: AuthPage, name: 'invite' },
    {
      path: '/',
      component: ShellPage,
      children: [
        { path: 'p/overview', name: 'platform-home', component: OverviewPage },
        {
          path: 'p/apps',
          name: 'platform-apps',
          component: () => import('./apps/AppAdminPage.vue'),
        },
        {
          path: 'p/:section(' + sections + ')',
          name: 'platform-admin',
          component: admin,
          props: (r) => ({ section: r.params.section }),
        },
        { path: 't/:tenantId/overview', name: 'tenant-home', component: OverviewPage },
        {
          path: 't/:tenantId/downloads',
          name: 'downloads',
          component: () => import('./pages/DownloadsPage.vue'),
          props: true,
        },
        {
          path: 't/:tenantId/:section(members|roles|invites|audit)',
          name: 'tenant-admin',
          component: admin,
          props: (r) => ({
            section: r.params.section,
            tenantId: r.params.tenantId,
            permissions: useSession().permissions,
          }),
        },
        {
          path: 'apps/weight',
          name: 'weight',
          meta: { app: 'weight' },
          component: () => import('./weight/WeightPage.vue'),
        },
        {
          path: 'apps/games',
          name: 'game-entry',
          meta: { app: 'games' },
          component: () => import('./apps/WorkspaceAppEntry.vue'),
          props: { appCode: 'games' },
        },
        {
          path: 'apps/ledger',
          name: 'ledger-entry',
          meta: { app: 'ledger' },
          component: () => import('./apps/WorkspaceAppEntry.vue'),
          props: { appCode: 'ledger' },
        },
        {
          path: 't/:tenantId/ledger',
          name: 'tenant-ledger',
          meta: { app: 'ledger' },
          component: () => import('./ledger/LedgerPage.vue'),
        },
        {
          path: 't/:tenantId/games',
          name: 'tenant-games',
          meta: { app: 'games' },
          component: () => import('./games/GamesPage.vue'),
          props: true,
        },
        { path: 'account', name: 'account', component: AccountPage },
        { path: 'workspaces', name: 'workspaces', component: OverviewPage },
      ],
    },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})
export function homePath() {
  const s = useSession()
  return s.me?.platformAdmin
    ? '/p/overview'
    : s.activeTenantId
      ? '/t/' + s.activeTenantId + '/overview'
      : s.me?.memberships?.length
        ? '/t/' + s.me.memberships[0].tenantId + '/overview'
        : '/workspaces'
}
export function localNext(value: unknown) {
  return typeof value === 'string' &&
    value.startsWith('/') &&
    !value.startsWith('//') &&
    !value.includes('\\')
    ? value
    : homePath()
}
// Only an authenticated view can expire. Never repeat a pending mutation on sign-in.
window.addEventListener('icp:session-expired', () => {
  const s = useSession()
  if (!s.ready || !s.me) return
  const from = router.currentRoute.value
  void s.setMe(null)
  if (from.name === 'home' || from.name === 'invite' || from.name === 'login') return
  const next = from.path === '/account' ? from.path : from.fullPath
  void router.replace({ name: 'login', query: { expired: '1', next } })
})
router.beforeEach(async (to: RouteLocationNormalized, from) => {
  if (to.name === 'home') return
  const s = useSession()
  const refreshCatalog = s.ready && (to.meta.app || to.name === 'downloads') && to.path !== from.path
  if (!s.ready) await s.reload()
  if (to.name === 'invite') return
  if (!s.me) return to.name === 'login' ? true : { name: 'login', query: { next: to.fullPath } }
  if (s.me.mustChangePassword && to.name !== 'account')
    return { name: 'account', query: to.query.next ? { next: to.query.next } : {} }
  if (to.name === 'login') return localNext(to.query.next)
  if (String(to.name).startsWith('platform') && !s.me.platformAdmin) return homePath()
  const tenant = String(to.params.tenantId || '')
  if (tenant) {
    if (!s.me.memberships.some((m) => m.tenantId === tenant)) return homePath()
    if (tenant !== s.activeTenantId) await s.switchTenant(tenant)
    else if (refreshCatalog) await s.refreshWorkspace()
    if (to.name === 'downloads' && !s.canDownload) return '/t/' + tenant + '/overview'
    // The shell explains an unavailable app at its original URL without mounting it.
    if (to.meta.app && !s.apps.some((app) => app.code === to.meta.app)) return true
    if (to.name === 'tenant-admin' || to.meta.app) {
      const section = to.meta.app || String(to.params.section)
      if (
        !s.access?.menus.some((m) => (m.route === 'invitations' ? 'invites' : m.route) === section)
      )
        return '/t/' + tenant + '/overview'
    }
  } else if (refreshCatalog) await s.refreshWorkspace()
})

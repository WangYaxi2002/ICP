<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute } from 'vue-router'
import {
  ArrowDown,
  ArrowRight,
  ArrowUp,
  ArrowUpRight,
  Building2,
  Check,
  ChevronDown,
  LayoutGrid,
  ScrollText,
  UsersRound,
  X,
} from 'lucide-vue-next'
import Brand from '../components/Brand.vue'
import LanguageSelect from '../components/LanguageSelect.vue'
import ledger from './home-art/ledger.webp'
import weight from './home-art/weight.webp'
import games from './home-art/games.webp'
import './home.css'

const { t } = useI18n()
const sections = ['top', 'products', 'platform', 'faq']
const products = [
  { code: 'ledger', art: ledger, features: ['entries', 'budget', 'reports'] },
  { code: 'weight', art: weight, features: ['record', 'goals', 'history'] },
  { code: 'games', art: games, features: ['rooms', 'play', 'replay'] },
]
const capabilities = [
  { key: 'organizations', icon: Building2 },
  { key: 'members', icon: UsersRound },
  { key: 'access', icon: LayoutGrid },
  { key: 'audit', icon: ScrollText },
]
const questions = ['account', 'availability', 'mobile']
const selected = shallowRef(products[0])
const dialog = ref<HTMLDialogElement>()
async function showProduct(product: (typeof products)[number]) {
  selected.value = product
  await nextTick()
  dialog.value?.showModal()
}

const route = useRoute()
const header = ref<HTMLElement>()
const current = ref('top')
function updateSection() {
  if (!header.value) return
  const edge = header.value.offsetHeight
  if (window.scrollY + window.innerHeight >= document.documentElement.scrollHeight - 1) {
    // On tall screens the last two sections can share a scroll position.
    const target = document.getElementById(route.hash.slice(1))
    current.value = target && target.getBoundingClientRect().top >= edge - 1 ? target.id : 'faq'
    return
  }
  let active = 'top'
  for (const id of sections) {
    const section = document.getElementById(id)
    if (section && section.getBoundingClientRect().top <= edge + 1) active = id
  }
  current.value = active
}
watch(() => route.hash, updateSection)
onMounted(() => {
  updateSection()
  window.addEventListener('scroll', updateSection, { passive: true })
  window.addEventListener('resize', updateSection)
})
onUnmounted(() => {
  window.removeEventListener('scroll', updateSection)
  window.removeEventListener('resize', updateSection)
})
</script>

<template>
  <div class="home-page">
    <header ref="header" class="home-header">
      <div class="home-wrap">
        <RouterLink class="public-brand" to="#top" :aria-label="t('home.top')">
          <Brand />
          <i></i>
          <span>{{ t('general.product') }}</span>
        </RouterLink>
        <nav :aria-label="t('home.navigation')">
          <RouterLink
            v-for="section in sections"
            :key="section"
            :to="'#' + section"
            :class="{ active: current === section }"
            :aria-current="current === section ? 'location' : undefined"
          >
            {{ t('home.' + section) }}
          </RouterLink>
        </nav>
        <div class="home-actions">
          <LanguageSelect />
          <RouterLink to="/login" class="primary" data-testid="home-login">
            {{ t('home.login') }}<ArrowUpRight :size="16" />
          </RouterLink>
        </div>
      </div>
    </header>
    <main>
      <section id="top" class="home-hero">
        <div class="home-wrap">
          <div class="hero-copy">
            <h1>
              {{ t('home.headline') }}<br />
              {{ t('home.lead') }}<span>{{ t('home.highlight') }}</span>
            </h1>
            <p>{{ t('home.intro') }}</p>
            <div class="hero-actions">
              <RouterLink to="#products" class="primary">
                {{ t('home.explore') }}<ArrowDown :size="18" />
              </RouterLink>
              <RouterLink to="/login" class="button">
                {{ t('home.workspace') }}<ArrowRight :size="18" />
              </RouterLink>
            </div>
          </div>
          <img
            class="hero-art"
            src="./home-art/platform.webp"
            width="1536"
            height="1024"
            alt=""
            fetchpriority="high"
          />
        </div>
      </section>
      <section id="products" class="home-wrap home-section" aria-labelledby="product-title">
        <h2 id="product-title">{{ t('home.products') }}</h2>
        <div class="home-products">
          <button
            v-for="product in products"
            :key="product.code"
            class="product-card"
            :class="product.code"
            :data-testid="'product-' + product.code"
            aria-haspopup="dialog"
            @click="showProduct(product)"
          >
            <strong>{{ t('nav.' + product.code) }}</strong>
            <span class="product-copy">{{ t('home.' + product.code + '.summary') }}</span>
            <span class="product-more">{{ t('home.details') }}<ArrowRight :size="16" /></span>
            <img :src="product.art" alt="" />
          </button>
        </div>
      </section>
      <section id="platform" class="home-section home-platform" aria-labelledby="platform-title">
        <div class="home-wrap">
          <h2 id="platform-title">{{ t('home.platform') }}</h2>
          <div class="home-capabilities">
            <article v-for="item in capabilities" :key="item.key">
              <component :is="item.icon" :size="28" :stroke-width="1.7" />
              <h3>{{ t('home.' + item.key + '.title') }}</h3>
              <p>{{ t('home.' + item.key + '.description') }}</p>
            </article>
          </div>
        </div>
      </section>
      <section id="faq" class="home-wrap home-section home-faq" aria-labelledby="faq-title">
        <h2 id="faq-title">{{ t('home.faq') }}</h2>
        <details v-for="question in questions" :key="question">
          <summary>{{ t('home.' + question + '.question') }}<ChevronDown :size="18" /></summary>
          <p>{{ t('home.' + question + '.answer') }}</p>
        </details>
      </section>
    </main>
    <footer>
      <div class="home-wrap">
        <Brand />
        <RouterLink to="#top">{{ t('home.back') }}<ArrowUp :size="16" /></RouterLink>
      </div>
    </footer>
    <dialog
      ref="dialog"
      class="product-dialog"
      aria-labelledby="product-name"
      @click.self="dialog?.close()"
    >
      <div :class="selected.code">
        <header>
          <button class="icon-button" :aria-label="t('general.close')" @click="dialog?.close()">
            <X :size="20" />
          </button>
          <img :src="selected.art" alt="" />
          <h2 id="product-name">{{ t('nav.' + selected.code) }}</h2>
        </header>
        <ul>
          <li v-for="feature in selected.features" :key="feature">
            <Check :size="18" />{{ t('home.' + selected.code + '.' + feature) }}
          </li>
        </ul>
        <RouterLink :to="'/apps/' + selected.code" class="primary">
          {{ t('home.open', { app: t('nav.' + selected.code) }) }}<ArrowRight :size="17" />
        </RouterLink>
      </div>
    </dialog>
  </div>
</template>

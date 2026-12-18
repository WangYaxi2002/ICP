<script setup lang="ts">
import { Languages, ChevronDown } from 'lucide-vue-next'
import { useI18n } from 'vue-i18n'
import { setLanguage, type Language } from '../i18n'
const { locale, t } = useI18n()
</script>
<template>
  <label class="language-select">
    <Languages :size="16" />
    <select
      data-testid="locale"
      :aria-label="t('general.language')"
      :value="locale"
      @change="setLanguage(($event.target as HTMLSelectElement).value as Language)"
    >
      <option value="zh-CN">简体中文</option>
      <option value="en-US">English</option>
    </select>
    <ChevronDown :size="13" />
  </label>
</template>

<script setup lang="ts">
import { X } from 'lucide-vue-next'
import { t } from './model'
defineProps<{ title: string; busy?: boolean }>()
defineEmits<{ close: [] }>()
</script>
<template>
  <view class="wm-backdrop" @click.self="!busy && $emit('close')">
    <view class="wm-sheet" role="dialog" aria-modal="true" :aria-label="title">
      <view class="wm-handle" />
      <view class="wm-between wm-sheet-head"
        ><text class="wm-section-name">{{ title }}</text
        ><button class="wm-icon" :aria-label="t('close')" :disabled="busy" @click="$emit('close')">
          <X :size="21" /></button
      ></view>
      <slot />
    </view>
  </view>
</template>

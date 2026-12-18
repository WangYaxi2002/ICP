<script setup lang="ts">
import { Lightbulb, Pencil, Sparkles, MessagesSquare } from 'lucide-vue-next'
import { useI18n } from 'vue-i18n'
const { locale } = useI18n()
defineProps<{ kind: string }>()
</script>
<template>
  <div class="game-art" :class="'art-' + kind" aria-hidden="true">
    <span v-if="kind === 'gomoku'" class="mini-grid">
      <i
        v-for="n in 16"
        :key="n"
        :class="
          [1, 6, 11, 16].includes(n) ? 'stone dark' : [2, 5, 8, 14].includes(n) ? 'stone light' : ''
        "
      />
    </span>
    <div v-else-if="kind === 'draw'" class="mini-sketch">
      <Lightbulb :size="35" :stroke-width="1.5" /><Pencil class="mini-pencil" :size="28" />
    </div>
    <div v-else-if="kind === 'mind'" class="mini-mind">
      <MessagesSquare :size="49" :stroke-width="1.45" /><Sparkles :size="17" />
    </div>
    <div v-else class="mini-word">
      <i>{{ locale === 'zh-CN' ? '首' : 'A' }}</i
      ><i>{{ locale === 'zh-CN' ? '尾' : 'Z' }}</i>
    </div>
  </div>
</template>

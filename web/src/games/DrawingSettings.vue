<script setup lang="ts">
import { useI18n } from 'vue-i18n'

const cycles = defineModel<number>('cycles', { required: true })
const duration = defineModel<number>('duration', { required: true })
const { t } = useI18n()
</script>
<template>
  <div class="game-settings">
    <label class="game-field">
      {{ t('games.cycles') }}
      <select v-model="cycles" data-testid="game-cycles">
        <option v-for="n in [1, 2, 3]" :key="n" :value="n">{{ n }}</option>
      </select>
    </label>
    <label class="game-field">
      {{ t('games.duration') }}
      <select v-model="duration" data-testid="game-duration">
        <option v-for="n in [60, 90, 120]" :key="n" :value="n">
          {{ t('games.seconds', { n }) }}
        </option>
      </select>
    </label>
  </div>
</template>

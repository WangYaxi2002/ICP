<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import LedgerWorkspace from './LedgerWorkspace.vue'
const route = useRoute()
const tenantId = computed(() => String(route.params.tenantId || ''))
</script>
<template><LedgerWorkspace v-if="tenantId" :key="tenantId" :tenant-id="tenantId" /></template>

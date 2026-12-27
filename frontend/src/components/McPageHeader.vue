<template>
  <div class="plugin-page-header">
    <div class="header-meta">
      <span class="section-kicker">{{ kicker }}</span>
      <h2>{{ title }}</h2>
      <p v-if="description">{{ description }}</p>
    </div>
    <div class="header-actions">
      <slot name="actions" />
    </div>
  </div>
</template>

<script setup lang="ts">
withDefaults(
  defineProps<{
    title: string
    kicker?: string
    description?: string
  }>(),
  {
    kicker: 'MINECRAFT / JAVA EDITION',
    description: ''
  }
)
</script>

<style scoped>
.header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  justify-content: flex-end;
}
</style>

<script setup lang="ts">
import { Toaster } from 'vue-sonner'
</script>

<template>
  <RouterView />
  <Toaster
    position="top-center"
    :toast-options="{
      class: '!rounded-xl !border-border/80 !bg-card !text-foreground !shadow-md',
    }"
  />
</template>

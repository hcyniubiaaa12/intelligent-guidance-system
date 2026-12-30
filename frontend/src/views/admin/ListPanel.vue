<template>
  <section class="a-panel">
    <CollapsibleRoot v-model:open="showFilters">
      <CollapsibleContent>
        <form class="a-query" role="search" @submit.prevent="$emit('search')">
          <slot name="filters" />
          <div class="a-actions">
            <Button type="submit" class="a-btn"><AdminIcon :icon="Search" :size="16" />搜索</Button>
            <Button type="button" class="a-btn a-btn--ghost" @click="$emit('reset')">
              <AdminIcon :icon="RotateCcw" :size="16" />重置
            </Button>
          </div>
        </form>
      </CollapsibleContent>
      <div class="a-list-tools" :class="toolbarClass">
        <div class="a-actions"><slot name="actions" /></div>
        <div class="a-list-tools__right">
          <CollapsibleTrigger class="a-icon-btn" :title="filterLabel" :aria-label="filterLabel">
            <AdminIcon :icon="showFilters ? EyeOff : Search" :size="17" />
          </CollapsibleTrigger>
          <Button
            class="a-icon-btn"
            type="button"
            title="刷新列表"
            aria-label="刷新列表"
            :disabled="loading"
            @click="$emit('refresh')"
          ><AdminIcon :icon="RefreshCw" :size="16" :class="{ 'is-spinning': loading }" /></Button>
        </div>
      </div>
    </CollapsibleRoot>
    <slot />
  </section>
</template>

<script setup>
import { computed, ref } from 'vue'
import { EyeOff, RefreshCw, RotateCcw, Search } from 'lucide'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import { CollapsibleRoot, CollapsibleContent, CollapsibleTrigger } from '@animate-ui/vue/primitives/reka-ui/collapsible'
import AdminIcon from './AdminIcon'

defineProps({ loading: Boolean, toolbarClass: String })
defineEmits(['search', 'reset', 'refresh'])
const showFilters = ref(true)
const filterLabel = computed(() => showFilters.value ? '隐藏搜索' : '显示搜索')
</script>

<style>
.a-list-tools, .a-list-tools__right { display: flex; align-items: center; gap: 10px; }
.a-list-tools { justify-content: space-between; flex-wrap: wrap; margin-bottom: 16px; }
.a-list-tools__right { margin-left: auto; gap: 8px; }
.a-list-tools__right .a-icon-btn { width: 34px; height: 34px; border-radius: 50%; border: 1px solid var(--line-strong); }
.a-list-tools__right .a-icon-btn:hover { border-color: var(--accent); }
</style>

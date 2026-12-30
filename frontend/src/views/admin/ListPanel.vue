<template>
  <CollapsibleRoot v-model:open="showFilters">
    <CollapsibleContent v-if="$slots.filters">
      <div class="a-filters">
        <form class="a-panel a-query" role="search" @submit.prevent="$emit('search')">
          <slot name="filters" />
          <div class="a-actions">
            <Button type="button" class="a-btn a-btn--ghost" @click="$emit('reset')">重置</Button>
            <Button type="submit" class="a-btn">搜索</Button>
          </div>
        </form>
      </div>
    </CollapsibleContent>
    <section class="a-panel a-list">
      <div class="a-list-tools" :class="toolbarClass">
        <h2 class="a-panel__title">{{ $route.meta.title }}</h2>
        <slot name="quick-filter" />
        <div class="a-list-tools__right">
          <slot name="actions" />
          <CollapsibleTrigger v-if="$slots.filters" class="a-icon-btn a-filter-toggle" :title="filterLabel" :aria-label="filterLabel">
            <AdminIcon :icon="Search" :size="16" />
          </CollapsibleTrigger>
          <Button
            class="a-icon-btn"
            type="button"
            title="刷新列表"
            aria-label="刷新列表"
            :disabled="loading"
            @click="$emit('refresh')"
          ><AdminIcon :icon="RefreshCw" :size="16" :class="{ 'is-spinning': loading }" /></Button>
          <slot name="tools" />
        </div>
      </div>
      <slot />
    </section>
  </CollapsibleRoot>
</template>

<script setup>
import { computed, ref } from 'vue'
import { RefreshCw, Search } from 'lucide'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import { CollapsibleRoot, CollapsibleContent, CollapsibleTrigger } from '@animate-ui/vue/primitives/reka-ui/collapsible'
import AdminIcon from './AdminIcon'

defineProps({ loading: Boolean, toolbarClass: String })
defineEmits(['search', 'reset', 'refresh'])
const showFilters = ref(true)
const filterLabel = computed(() => showFilters.value ? '隐藏搜索' : '显示搜索')
</script>

<style>
.a-filters { padding-bottom: 12px; }
.a-list-tools, .a-list-tools__right { display: flex; align-items: center; }
.a-list-tools { gap: 20px; margin-bottom: 12px; }
.a-list-tools .a-panel__title { flex: none; }
.a-list-tools__right { margin-left: auto; gap: 8px; }
.a-list-tools__right .a-btn { margin-right: 4px; border-radius: var(--r-md); padding: 0 13px; gap: 5px; }
.a-list-tools__right .a-icon-btn {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  border: 1px solid var(--line);
  color: var(--ink-2);
  transition: background-color .15s, color .15s, border-color .15s;
}
.a-list-tools__right .a-icon-btn:is(:hover, :focus-visible, [data-state="open"]) {
  border-color: var(--accent);
  color: var(--blue);
  background-color: var(--wash-accent);
}
.a-list-tools__right .a-filter-toggle[aria-expanded="true"] {
  border-color: var(--accent);
  color: white;
  background-color: var(--accent);
}
</style>

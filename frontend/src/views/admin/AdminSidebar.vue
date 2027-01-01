<template>
  <aside class="a-side" :class="{ 'a-side--collapsed': collapsed }">
    <div class="a-brand">
      <router-link to="/admin/dashboard" aria-label="医向导首页">
        <span class="a-brand__symbol"><BrandMark class="a-brand__logo" /></span>
        <span v-if="!collapsed">医向导</span>
      </router-link>
    </div>
    <nav class="a-nav" aria-label="管理菜单">
      <router-link
        v-for="item in primary"
        :key="item.path"
        v-slot="{ href, navigate, isActive }"
        :to="item.path"
        custom
      >
        <RippleButton as-child :tap-scale="0.97">
          <a
            :href="href"
            class="a-nav__item"
            :class="{ 'router-link-active': isActive }"
            :aria-current="route.path === item.path ? 'page' : undefined"
            :aria-label="item.title"
            :title="collapsed ? item.title : undefined"
            @click="navigate"
          >
            <AdminIcon :icon="item.icon" :size="20" />
            <span v-if="!collapsed">{{ item.title }}</span>
            <RippleButtonRipples color="rgba(255, 255, 255, 0.24)" />
          </a>
        </RippleButton>
      </router-link>
      <AdminMenu
        v-if="collapsed"
        ripple
        class="a-nav__item"
        :class="{ 'is-selected': inSettings }"
        title="系统配置"
        aria-label="系统配置"
        side="right"
        align="start"
        :items="settings.map(item => ({ key: item.path, label: item.title }))"
        @select="router.push($event)"
      >
        <AdminIcon :icon="Settings" :size="20" />
      </AdminMenu>
      <CollapsibleRoot v-else v-model:open="expanded">
        <CollapsibleTrigger as-child>
          <RippleButton
            type="button"
            :tap-scale="0.97"
            class="a-nav__item a-nav__toggle"
            :class="{ 'in-settings': inSettings }"
          >
            <AdminIcon :icon="Settings" :size="20" />系统配置
            <AdminIcon class="a-nav__arrow" :icon="ChevronDown" :size="16" />
            <RippleButtonRipples color="rgba(255, 255, 255, 0.24)" />
          </RippleButton>
        </CollapsibleTrigger>
        <CollapsibleContent>
          <router-link
            v-for="item in settings"
            :key="item.path"
            v-slot="{ href, navigate, isActive }"
            :to="item.path"
            custom
          >
            <RippleButton as-child :tap-scale="0.97">
              <a
                :href="href"
                class="a-nav__item a-nav__sub"
                :class="{ 'router-link-active': isActive }"
                :aria-current="route.path === item.path ? 'page' : undefined"
                @click="navigate"
              >
                {{ item.title }}
                <RippleButtonRipples color="rgba(255, 255, 255, 0.24)" />
              </a>
            </RippleButton>
          </router-link>
        </CollapsibleContent>
      </CollapsibleRoot>
    </nav>
  </aside>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ChevronDown, Settings } from 'lucide'
import { RippleButton, RippleButtonRipples } from '@animate-ui/vue/primitives/buttons/ripple'
import { CollapsibleRoot, CollapsibleContent, CollapsibleTrigger } from '@animate-ui/vue/primitives/reka-ui/collapsible'
import BrandMark from '../common/BrandMark.vue'
import AdminIcon from './AdminIcon'
import AdminMenu from './AdminMenu.vue'

const props = defineProps({
  pages: { type: Array, required: true },
  collapsed: Boolean
})
const route = useRoute()
const router = useRouter()
const primary = computed(() => props.pages.filter(p => !p.parent))
const settings = computed(() => props.pages.filter(p => p.parent))
const inSettings = computed(() => Boolean(route.meta.parentTitle))
const expanded = ref(inSettings.value)
watch(() => [route.path, props.collapsed], () => {
  if (inSettings.value) expanded.value = true
})
</script>

<style>
.a-side {
  position: sticky;
  top: 0;
  flex: none;
  width: 208px;
  height: 100vh;
  height: 100dvh;
  overflow-y: auto;
  overflow-x: hidden;
  background: #1a1f2e;
  color: #cdd6e4;
  transition: width .22s ease;
  scrollbar-width: thin;
  scrollbar-color: #455065 transparent;
}
.a-side--collapsed { width: 60px; }
.a-brand {
  padding: 0 17px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 64px;
  color: white;
}
.a-brand a {
  display: flex;
  align-items: center;
  gap: 11px;
  color: inherit;
  font-size: 16px;
  font-weight: 600;
  letter-spacing: .5px;
  text-decoration: none;
  white-space: nowrap;
}
.a-brand__symbol {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  padding: 3px;
  background: #f6f8fc;
  border-radius: 8px;
  flex: none;
}
.a-brand__logo {
  width: 100%;
  height: 100%;
}
.a-side--collapsed .a-brand { padding: 0; justify-content: center; }
.a-nav { padding: 12px 10px; }
.a-nav__item {
  display: flex;
  align-items: center;
  width: 100%;
  height: 46px;
  margin-bottom: 5px;
  padding: 0 18px;
  gap: 15px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  font: var(--a-text-size)/1.5 var(--sans);
  text-decoration: none;
  white-space: nowrap;
  color: inherit;
  cursor: pointer;
  transition: background-color .16s, color .16s;
}
.a-side--collapsed .a-nav { padding: 12px 8px; }
.a-side--collapsed .a-nav__item { justify-content: center; padding: 0; }
.a-nav__item:hover, .a-nav__item.in-settings { color: white; background: #ffffff12; }
.a-nav__item.router-link-active, .a-nav__item.is-selected { color: white; background: var(--accent); }
.a-nav__arrow { margin-left: auto; transition: transform .2s; }
.a-nav__toggle[aria-expanded="true"] .a-nav__arrow { transform: rotate(180deg); }
.a-nav__sub { padding-left: 53px; height: 42px; }
</style>

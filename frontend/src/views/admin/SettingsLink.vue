<template>
  <AnimateIcon class="a-settings" animate-on-hover>
    <Button as-child>
      <router-link :to="to" class="a-text-link a-settings__link">
        <IconWrapper v-slot="{ variants, controls }" :animations="gear">
          <motion.span class="a-settings__gear" :variants="variants.group" initial="initial" :animate="controls">
            <AdminIcon :icon="Settings" />
          </motion.span>
        </IconWrapper>
        <slot />
      </router-link>
    </Button>
  </AnimateIcon>
</template>

<script setup>
import { AnimateIcon, IconWrapper } from '@animate-ui/vue/icons'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import { Settings } from 'lucide'
import { motion } from 'motion-v'
import AdminIcon from './AdminIcon'

defineProps({ to: { type: String, required: true } })

const gear = {
  default: {
    group: {
      initial: { rotate: 0, transition: { duration: .2, ease: 'easeOut' } },
      animate: { rotate: 60, transition: { duration: .36, ease: 'easeOut' } }
    }
  }
}
</script>

<style>
.a-settings, .a-settings__gear { display: inline-flex; }
.a-text-link.a-settings__link {
  min-height: 34px;
  padding: 0 16px;
  gap: 7px;
  border-radius: var(--r-sm);
  text-underline-offset: 4px;
  transition: background-color .15s, color .15s;
}
.a-settings__link:is(:hover, :focus-visible) { background-color: var(--wash-accent); }
</style>

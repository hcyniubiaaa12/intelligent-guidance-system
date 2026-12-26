<template>
  <svg
    viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="currentColor"
    stroke-width="1.65" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"
  >
    <g v-if="part === 'abd'">
      <path d="M9 2.5v2c0 2 1.1 2.9 2.6 3.3-.8 1.9-.6 4.6-3.2 4.6H7a4.5 4.5 0 0 0-4.5 4.5v4.6"/>
      <path d="M12.4 2.5v1.7c0 1.4.8 1.8 2.2 1.3 3.6-1.3 6.9 1.4 6.9 5.8 0 5.9-3.3 9.4-8 9.4-4.4 0-4.6-4.5-6.6-4.5-.7 0-1.1.5-1.1 1.4v3.9"/>
    </g>
    <g v-else-if="part === 'head'">
      <path d="M10 21v-2.8H7a1.7 1.7 0 0 1-1.7-1.7V14H3l2.4-4.4A7.6 7.6 0 1 1 19 14c-1.2 1.4-1.4 2-1.4 3.5V21"/>
      <path d="m13.4 6.4-2.8 4h3.6l-2.7 3.9"/>
    </g>
    <g v-else-if="part === 'chest'">
      <path d="M12 21C8.7 18.9 2 13.9 2 8.6A5.45 5.45 0 0 1 12 5.5 5.45 5.45 0 0 1 22 8.6C22 13.9 15.3 18.9 12 21Z"/>
      <path d="M6.4 12h3l1.5-3.4 2.1 6.2 1.6-3.1h3"/>
    </g>
    <g v-else-if="part === 'waist'">
      <path d="M9 8v2m6-2v2m-6 5v2m6-2v2"/>
      <path v-for="y in [0, 7, 14]" :key="y" :transform="`translate(0 ${y})`"
        d="M8 3.5v-1h8v1h1.8a1.5 1.5 0 0 1 0 3H16v1H8v-1H6.2a1.5 1.5 0 0 1 0-3Z"/>
    </g>
    <g v-else-if="part === 'skin'">
      <path d="M7.7 20.7 3 12.8c-1.2-2 .9-3.4 2.2-1.8l2.6 3.1V5.7a1.6 1.6 0 0 1 3.2 0v4-6.2a1.6 1.6 0 0 1 3.2 0v6.1-4.3a1.6 1.6 0 1 1 3.2 0v5.2-2.8a1.6 1.6 0 0 1 3.2 0V14c0 3.4-1.1 5.1-2.5 7.2" />
      <path d="M12 13.2h.1m3.4 1h.1m-5 2.1h.1m3.4 1.2h.1" stroke-width="2.3"/>
    </g>
    <g v-else>
      <rect x="3" y="3" width="7" height="7" rx="1.6"/>
      <rect x="14" y="3" width="7" height="7" rx="1.6"/>
      <rect x="3" y="14" width="7" height="7" rx="1.6"/>
      <rect x="14" y="14" width="7" height="7" rx="1.6"/>
    </g>
  </svg>
</template>

<script setup>
defineProps({ part: { type: String, required: true } })
</script>

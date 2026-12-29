<script setup>
import { useId } from 'vue'
const id = 'silk' + useId()
</script>
<template>
  <svg class="blossom" viewBox="-3 -3 106 106" fill="none" aria-hidden="true">
    <defs>
      <linearGradient
        v-for="(pair, k) in [
          ['#94bed9', '#123b71'],
          ['#507fac', '#0d2b53'],
          ['#45729b', '#172f59'],
          ['#e4c99c', '#ba814d']
        ]"
        :id="id + k"
        :key="k"
        x1=".22"
        y1="0"
        x2=".74"
        y2=".9"
      >
        <stop :stop-color="pair[0]" />
        <stop offset="1" :stop-color="pair[1]" />
      </linearGradient>
    </defs>
    <g v-for="n in 4" :key="n" :transform="'rotate(' + (n - 1) * 90 + ' 50 50)'">
      <path
        d="M42 45C33 40 26 33 26 22C26 11 35 3 48 3C64 3 72 14 71 27C66 27 60 29 55 34C59 23 57 13 48 13C39 13 36 23 38 30C39 36 41 40 42 45Z"
        :fill="'url(#' + id + (n - 1) + ')'"
      />
      <path
        d="M31 33C26 21 34 7 46 8C58 9 62 21 55 34C61 27 59 9 47 6C36 4 23 17 31 33Z"
        fill="#fff"
        opacity=".26"
      />
    </g>
    <path d="m50 35 3.9 10.8L65 50l-11.1 4.1L50 65l-4.1-10.9L35 50l10.9-4.2Z" fill="#b78754" />
  </svg>
</template>

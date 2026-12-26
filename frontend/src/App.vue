<template>
  <!-- 过期重登需卸载旧会话的局部状态；首页原地打开弹窗不触发路由切换。 -->
  <router-view :key="$route.name === 'login'" />
</template>

<script setup>
</script>

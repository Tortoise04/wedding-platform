<template>
  <router-view />
  <!-- 全局「小缘」浮窗:所有页面右下角,登录页不显示 -->
  <AgentDock />
</template>

<script setup>
// 根组件:路由出口 + 全局助手浮窗(按路由自行决定是否显示)。
import AgentDock from '@/components/AgentDock.vue'
</script>

<style>
html, body, #app {
  margin: 0;
  padding: 0;
  height: 100%;
  background: #f5f7fa;
}
</style>

<template>
  <router-view />
  <!-- 全局「小缘」浮窗:所有页面右下角,登录页不显示 -->
  <AgentDock />
</template>

<script setup>
// 根组件:路由出口 + 全局助手浮窗(按路由自行决定是否显示)。
import { onMounted } from 'vue'
import AgentDock from '@/components/AgentDock.vue'
import http from '@/api/http'
import { registerCategories } from '@/lib/imagery'

// 启动时把 /api/categories 的分类名注册进 imagery 名称表：分类改名/排序后前端不必跟着改硬编码。
// 失败静默：imagery.js 自带静态兜底映射，分类接口不可用也不影响任何页面渲染。
onMounted(async () => {
  try {
    const data = await http.get('/categories')
    registerCategories(data)
  } catch (e) {
    // 静默降级：沿用静态名称映射
  }
})
</script>

<style>
html, body, #app {
  margin: 0;
  padding: 0;
  height: 100%;
  background: #f5f7fa;
}
</style>

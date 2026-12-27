<template>
  <div class="mc-plugin-app">
    <el-config-provider :locale="zhCn">
      <router-view />
    </el-config-provider>
  </div>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted } from 'vue'
import { ElConfigProvider } from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { usePluginStore } from '@/stores/plugin'
import { installWujieSelectPopperFix } from '@/utils/wujiePopperFix'

const pluginStore = usePluginStore()

// Wujie 沙箱下 el-select 弹层定位漂移的运行时修正
let teardownPopperFix: (() => void) | null = null

onMounted(() => {
  teardownPopperFix = installWujieSelectPopperFix()
  // 非组件树初始化路径（如 dev 模式）也补一次 props 同步与就绪通知
  pluginStore.syncFromWujieProps()
  pluginStore.initSDK()
  pluginStore.ready()
})

onUnmounted(() => {
  teardownPopperFix?.()
  pluginStore.destroySDK()
})
</script>

<style lang="scss">
.mc-plugin-app {
  width: 100%;
  height: 100%;
  overflow: auto;
  background-color: var(--el-bg-color-page);
  color: var(--el-text-color-primary);
}
</style>

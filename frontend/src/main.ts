import { createApp, nextTick, type App as VueApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import 'element-plus/dist/index.css'
import 'element-plus/theme-chalk/dark/css-vars.css'

import App from './App.vue'
import { createPluginRouter } from './router'
import { usePluginStore } from './stores/plugin'
import { detectMode } from './utils/runtime'
import './styles/index.scss'

// 暗色单主题（ADR-0007）：与宿主主应用保持一致，无明暗切换
document.documentElement.classList.add('dark')

let app: VueApp<Element> | null = null
let pluginStore: ReturnType<typeof usePluginStore> | null = null

function render(props: Record<string, any> = {}): void {
  if (app) {
    destroyApp()
  }

  app = createApp(App)
  for (const [key, component] of Object.entries(ElementPlusIconsVue)) {
    app.component(key, component)
  }

  const pinia = createPinia()
  app.use(pinia)
  pluginStore = usePluginStore()

  const mode = detectMode(props)
  if (mode === 'wujie') {
    pluginStore.initSDK()
    pluginStore.syncFromWujieProps()
  }

  const router = createPluginRouter(props)
  app.use(router)
  app.use(ElementPlus)

  const container = props.container
    ? (typeof props.container === 'string'
        ? document.querySelector(props.container)
        : props.container)
    : document.getElementById('app')

  if (!container) {
    throw new Error('[Minecraft Plugin] 找不到挂载容器')
  }

  // 部分宿主环境（jsdom / 个别 Wujie 沙箱）里 hash history 不会发出初始导航，
  // 导致 currentRoute 停在 "/"（matched 为空）而首屏白屏。
  // 因此挂载后补一次导航 —— 但**必须尊重当前地址**：
  //   1. Wujie 传入的 props.route 优先级最高（宿主指定要打开的页面）
  //   2. 否则取当前 hash（用户/宿主直接打开某个菜单地址）
  //   3. 最后才回落到 //dashboard
  const ensureRouted = (): void => {
    if (router.currentRoute.value.matched.length) return
    const fromProps = props?.route ? String(props.route) : ''
    const fromHash = router.options.history.location
      ? String(router.options.history.location).replace(/^#/, '')
      : ''
    const target =
      (fromProps && fromProps !== '/' ? fromProps : '') ||
      (fromHash && fromHash !== '/' ? fromHash : '') ||
      '/dashboard'
    void router.replace(target).catch(() => {})
  }

  let mounted = false
  const doMount = (): void => {
    if (mounted || !app) return
    mounted = true
    app.mount(container)
    // 挂载后再补导航：router 已接管组件树，此时导航能正常驱动 router-view。
    // 用 nextTick 确保 router-view 已完成首次订阅。
    nextTick(ensureRouted)
    // 再兜一层：某些环境下首次导航在挂载瞬间尚未完成，延迟再试一次
    setTimeout(ensureRouted, 30)
  }

  // 挂载是唯一入口；导航统一在挂载后做，避免在 router 接管组件树之前空跑
  Promise.resolve().then(doMount)
  // 双保险：即使微任务被宿主环境卡住，也确保挂载
  setTimeout(doMount, 50)
}

function destroyApp(): void {
  pluginStore?.destroySDK()
  pluginStore = null
  app?.unmount()
  app = null
}

const bootstrap = async (): Promise<void> => {
  console.log('[Minecraft Plugin] Wujie bootstrap')
}

const mount = async (props: Record<string, any> = {}): Promise<void> => {
  render(props)
}

const unmount = async (): Promise<void> => {
  destroyApp()
}

export { bootstrap, mount, unmount }

if (window.__POWERED_BY_WUJIE__) {
  window.__WUJIE_MOUNT = () => mount(window.$wujie?.props || {})
  window.__WUJIE_UNMOUNT = () => unmount()
} else {
  render()
}

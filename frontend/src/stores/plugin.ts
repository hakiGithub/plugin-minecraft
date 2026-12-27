/**
 * 插件状态管理：Wujie props 同步（instanceId / gameCode / token）
 */
import { defineStore } from 'pinia'
import { ref } from 'vue'
import { PluginSDK, getPluginSDK } from '@/utils/pluginSDK'
import type { InitPayload, AuthPayload } from '@/utils/pluginSDK'

/** 契约 §1：本插件固定 gameCode */
export const GAME_CODE = 'minecraft'

export const usePluginStore = defineStore('plugin', () => {
  const sdk = ref<PluginSDK | null>(null)
  const instanceId = ref<number | null>(null)
  const instanceName = ref<string>('')
  const gameCode = ref<string>(GAME_CODE)
  const token = ref<string>('')
  const isReady = ref(false)

  /** 初始化 SDK 并监听宿主消息 */
  function initSDK(): void {
    if (sdk.value) {
      return
    }
    const pluginSDK = getPluginSDK({ debug: false })

    pluginSDK.on('INIT', (payload: InitPayload) => applyInit(payload))
    pluginSDK.on('INSTANCE_CHANGE', (payload: InitPayload) => applyInit(payload))
    pluginSDK.on('AUTH', (payload: AuthPayload) => applyAuth(payload))
    pluginSDK.on('AUTH_CHANGE', (payload: AuthPayload) => applyAuth(payload))

    pluginSDK.init()
    sdk.value = pluginSDK
  }

  function destroySDK(): void {
    sdk.value?.destroy()
    sdk.value = null
    isReady.value = false
  }

  /** 从 Wujie props 直接同步（SDK 消息之外的兜底路径） */
  function syncFromWujieProps(): void {
    try {
      const props = window.$wujie?.props || {}
      const inst = props.instance ?? props.instanceInfo ?? props
      const id = Number(inst?.instanceId ?? props.instanceId ?? NaN)
      if (!Number.isNaN(id) && id !== null) {
        instanceId.value = id
        instanceName.value = String(inst?.instanceName ?? props.instanceName ?? '')
      }
      const code = inst?.gameCode ?? props.gameCode
      if (typeof code === 'string' && code) {
        gameCode.value = code
      }
      const t = props.auth?.token || props.token
      if (typeof t === 'string' && t) {
        token.value = t
        localStorage.setItem('token', t)
      }
    } catch {
      /* ignore */
    }
  }

  /** 通知主应用子应用已就绪 */
  function ready(): void {
    sdk.value?.ready()
    isReady.value = true
  }

  function applyInit(payload: InitPayload): void {
    if (payload && typeof payload.instanceId === 'number') {
      instanceId.value = payload.instanceId
      instanceName.value = payload.instanceName ?? ''
    }
    if (payload?.gameCode) {
      gameCode.value = payload.gameCode
    }
  }

  function applyAuth(payload: AuthPayload): void {
    if (payload?.token) {
      token.value = payload.token
      localStorage.setItem('token', payload.token)
    }
  }

  return {
    sdk,
    instanceId,
    instanceName,
    gameCode,
    token,
    isReady,
    initSDK,
    destroySDK,
    syncFromWujieProps,
    ready
  }
})

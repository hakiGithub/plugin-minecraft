/// <reference types="vite/client" />

declare global {
  interface Window {
    __POWERED_BY_WUJIE__?: boolean
    __WUJIE_MOUNT?: () => void
    __WUJIE_UNMOUNT?: () => void
    $wujie?: {
      props?: Record<string, any>
      bus?: {
        $on: (event: string, handler: (...args: any[]) => void) => void
        $emit: (event: string, ...args: any[]) => void
        $off: (event: string, handler?: (...args: any[]) => void) => void
      }
    }
  }
}

export {}

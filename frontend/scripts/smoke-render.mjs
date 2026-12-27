/**
 * 构建产物渲染冒烟测试（9 个契约路由）。
 *
 * 用 global-jsdom 安装 jsdom 到 globalThis，以真实 ES 模块方式 import 产物入口，
 * 让路由懒加载的相对路径 chunk 正常解析，验证每个契约路由都能渲染出页面内容。
 *
 * 关键设计：**每个路由起一个独立 Node 子进程**。
 *   jsdom 的 hash-history 不支持运行期导航（router.push / location.hash 都不会
 *   驱动 vue-router 更新 currentRoute），所以只能"设置初始 URL + 冷启动"来验证；
 *   而多次 global-jsdom 在同一进程内反复覆盖 globalThis 会让 Vue / vue-router
 *   模块单例串味（出现假的 "Cannot read properties of undefined (reading 'query')"）。
 *   因此这里用 `--once <path>` 子进程模式，每次干净启动。
 *
 * 该测试曾抓到两个真实缺陷（仅构建通过发现不了）：
 *   1. 首屏白屏：vue-router 首次导航是异步的，mount 早于导航完成时
 *      router-view 渲染成空注释占位符。
 *   2. 兜底导航未尊重当前地址：直接打开 /console 会被错误重定向到 /dashboard。
 *
 * 用法：
 *   node scripts/smoke-render.mjs          # 跑全部 9 个路由
 *   node scripts/smoke-render.mjs --once /console   # 只跑某个路由（内部使用）
 */
import { readFileSync, readdirSync } from 'node:fs'
import { join, dirname } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { execFile } from 'node:child_process'
import { promisify } from 'node:util'

const execFileAsync = promisify(execFile)

const here = dirname(fileURLToPath(import.meta.url))
const uiDir = join(here, '..', '..', 'plugin-minecraft-core', 'src', 'main', 'resources', 'ui')
const assetsDir = join(uiDir, 'assets')

/** 契约 §2.1：path -> 页面上必须出现的标志文本 */
const CONTRACT_ROUTES = [
  ['/dashboard', ['概览', '在线玩家', 'TPS', '内存占用', '服务器版本', '快捷操作']],
  ['/console', ['控制台', '快捷命令', '危险命令']],
  ['/players', ['玩家管理', '在线玩家', '封禁名单', '白名单']],
  ['/worlds', ['世界管理', '世界列表', '难度', '天气']],
  ['/plugins', ['插件与模组', '已安装', '从 Modrinth 安装', '服务端已加载']],
  ['/settings', ['服务器配置', 'online-mode', '需重启生效', '高危']],
  ['/logs', ['日志', '崩溃报告', '跟随最新']],
  ['/backups', ['备份', '创建备份', '尚无备份']],
  ['/schedules', ['定时任务', '新建任务', '尚无定时任务']]
]

async function renderOnce(path) {
  const globalJsdom = (await import('global-jsdom')).default
  const html = readFileSync(join(uiDir, 'index.html'), 'utf8')
  const mainJs = readdirSync(assetsDir).find((f) => /^index-.*\.js$/.test(f))
  if (!mainJs) throw new Error('未找到入口 JS，请先 npm run build')

  const cleanup = globalJsdom(html, { url: `http://localhost/#${path}` })

  const captured = []
  const origError = console.error
  console.error = (...args) => captured.push(args.map(String).join(' '))

  const stubFetch = async () => ({
    ok: true,
    status: 200,
    json: async () => ({ code: 200, message: 'ok', data: null }),
    text: async () => ''
  })
  Object.defineProperty(globalThis, 'fetch', { value: stubFetch, configurable: true, writable: true })
  Object.defineProperty(window, 'fetch', { value: stubFetch, configurable: true, writable: true })

  const RO = class {
    observe() {}
    unobserve() {}
    disconnect() {}
  }
  globalThis.ResizeObserver = RO
  window.ResizeObserver = RO
  globalThis.IntersectionObserver = RO
  window.IntersectionObserver = RO
  window.scrollTo = () => {}
  if (!window.Element.prototype.scrollTo) window.Element.prototype.scrollTo = () => {}

  await import(pathToFileURL(join(assetsDir, mainJs)).href)

  let text = ''
  let len = 0
  for (let i = 0; i < 60; i += 1) {
    await new Promise((r) => setTimeout(r, 50))
    const app = document.getElementById('app')
    text = app?.textContent ?? ''
    len = app?.innerHTML.length ?? 0
    if (len > 200) break
  }

  console.error = origError
  const hash = window.location.hash
  cleanup()
  return {
    text,
    len,
    hash,
    errors: captured.filter((e) => !/Not implemented|Could not parse CSS/.test(e))
  }
}

// ---- 子进程模式：只渲染一个路由并打印 JSON ----
if (process.argv[2] === '--once') {
  const path = process.argv[3] || '/dashboard'
  try {
    const r = await renderOnce(path)
    process.stdout.write('@@RESULT@@' + JSON.stringify(r))
  } catch (e) {
    process.stdout.write('@@RESULT@@' + JSON.stringify({ text: '', len: 0, hash: '', errors: [String(e.message)] }))
  }
  process.exit(0)
}

// ---- 主模式：逐路由起子进程 ----
console.log('=== 构建产物渲染冒烟测试（契约 §2.1 九项路由）===\n')
let failed = false
for (const [path, markers] of CONTRACT_ROUTES) {
  let r
  try {
    const { stdout } = await execFileAsync(process.execPath, [fileURLToPath(import.meta.url), '--once', path], {
      cwd: join(here, '..'),
      timeout: 60000
    })
    const idx = stdout.indexOf('@@RESULT@@')
    r = JSON.parse(stdout.slice(idx + '@@RESULT@@'.length))
  } catch (e) {
    r = { text: '', len: 0, hash: '', errors: [`子进程失败: ${e.message}`] }
  }
  const missing = markers.filter((m) => !(r.text || '').includes(m))
  const hashOk = r.hash === `#${path}`
  const ok = missing.length === 0 && r.len > 200 && hashOk
  if (!ok) failed = true
  console.log(
    `${ok ? 'OK  ' : 'FAIL'} ${path.padEnd(12)} 渲染 ${String(r.len).padStart(6)} 字符  hash=${String(r.hash).padEnd(14)}` +
      (missing.length ? ` 缺失:[${missing.join(',')}]` : '') +
      (hashOk ? '' : ` hash不符`) +
      (r.errors?.length ? `  错误:${r.errors[0].slice(0, 70)}` : '')
  )
}
console.log(`\n结果: ${failed ? 'FAIL' : 'PASS'}`)
process.exit(failed ? 1 : 0)

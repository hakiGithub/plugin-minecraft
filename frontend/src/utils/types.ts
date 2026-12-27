/**
 * Element Plus 的 el-table 行插槽类型是弱类型（`DefaultRow = Record<PropertyKey, any>`），
 * `#default="{ row }"` 里的 row 会被推断成 DefaultRow，传给强类型函数时会报 TS2345。
 *
 * 这里提供一个零运行时开销的转换助手，在调用点显式声明期望的行类型，
 * 既保留页面的类型安全，又不用把整个表格组件泛型化。
 *
 * 用法：`<el-button @click="onKick(as<OnlinePlayer>(row))">`
 */
export function as<T>(row: unknown): T {
  return row as T
}

export default as

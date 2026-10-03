import { toast } from 'vue-sonner'

import { FROZEN_ERROR_NAME } from '@/api/registration'

/**
 * catch 块里「冻结不重复提示」的收口。
 *
 * <p>api 层守卫拦截冻结表时**已经**弹过一次 toast 并 reject 一个 FrozenFormError。
 * 组件的 catch 若无条件 `toast.error(err.message)`，用户就会看到两条提示，第二条
 * 还是一句内部串（`表单已冻结，无法添加报名`），比只显示后端文案更糟。
 *
 * <p>本函数是 `toast.error(err instanceof Error ? err.message : fallback)` 的
 * 直接替换：冻结错误静默跳过，其他错误照常上报 —— 后端 400 返回的 detail
 * 文本才是用户真正需要看到的信息。
 */

/**
 * 判断一个 catch 到的值是不是冻结哨兵。
 *
 * <p>**为什么不能用 `err instanceof FrozenFormError`**：类身份依赖模块求值。
 * Vite HMR 热更新 api/registration.ts 时该模块会被重新求值出一个**新的** class
 * 对象，而 `lib/frozenError.ts` 若没一起被重载，它闭包里引用的仍是旧 class。
 * 于是旧 class 的原型不在新 class 的原型链上 → `instanceof` 静默返回 false →
 * 守卫的提示被当成普通错误又弹一遍，双 toast 回归且**没有任何报错**。
 *
 * <p>实测（探针 A1/A2）：结构完全相同、但来自重新求值模块的 error 是
 * `instanceof Error` 却不是 `instanceof FrozenFormError`，而 `err.name` 匹配。
 *
 * <p>字符串 name 是跨模块求值唯一稳定的身份：它写在实例字段上，
 * 不依赖任何原型链或闭包引用。
 */
export function isFrozenFormError(err: unknown): boolean {
  return (
    typeof err === 'object' &&
    err !== null &&
    (err as { name?: unknown }).name === FROZEN_ERROR_NAME
  )
}

export function toastErrorUnlessFrozen(err: unknown, fallback: string): void {
  if (isFrozenFormError(err)) return
  toast.error(err instanceof Error ? err.message : fallback)
}

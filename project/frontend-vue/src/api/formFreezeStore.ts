/**
 * 报名表冻结状态的模块级缓存。
 *
 * <p>为什么单独成文件：守卫本身必须住在 api/registration.ts（所有写请求的必经之路），
 * 但**清缓存**需要被 stores/auth.ts 在登出时调用。让 store 反向依赖整个
 * api/registration 会把 vue-sonner / http 一起拖进 store 的依赖图（且极易成环），
 * 所以把「状态的存放 + 读写」抽到这个零依赖的小模块，两边都只引它。
 *
 * <p>为什么需要缓存：调用方不必为了判断「这张表能不能写」先拉一遍表详情。
 * `markFormFrozen` 在读到 RegistrationForm 时调用，`isFormFrozen` 在写操作前查。
 *
 * <p>缓存 miss（表还没被读过）时 isFormFrozen 返回 false —— 方向是安全的：
 * 漏拦只是把请求发出去让后端 400，而误拦会把正常表锁死。
 */

const frozenForms = new Map<number, boolean>()

/** 记录表状态（从任何读到 RegistrationForm 的地方调用） */
export function markFormFrozen(form: { id: number; frozen?: boolean } | null | undefined): void {
  if (form && typeof form.id === 'number') {
    frozenForms.set(form.id, form.frozen === true)
  }
}

export function isFormFrozen(formId: number): boolean {
  return frozenForms.get(formId) === true
}

/** 删单表缓存（删除报名表后调用，避免 id 复用时状态残留） */
export function forgetForm(formId: number): void {
  frozenForms.delete(formId)
}

/**
 * 清空全部缓存。
 *
 * <p>登出时必须调用：登出后不整页刷新，换账号登入时冻结状态会跨会话残留
 * （A 账号冻结过的表 id 在 B 账号下会被误判为不可写）。
 */
export function clearFrozenForms(): void {
  frozenForms.clear()
}

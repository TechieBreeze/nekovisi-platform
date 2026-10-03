/**
 * E2E 比赛全生命周期（Round 8 P2-4）—— 真实 OJ push 链路验证。
 *
 * 设计：
 * - OJ config id=4 指向 http://172.18.0.1:12345（容器内 gateway → dj-domserver:12345）
 * - 后端 DomjudgeClient 真实 HTTP 调用，验证完整 push 链路
 * - DJ admin 密码是手动重置的（容器从 persistent volume 启动时 user 表为空）
 *   详见 docs/操作/2026-10-03-domjudge-admin-reset.md
 *
 * 覆盖真实端到端：
 * 1. 登录 + 创建测试比赛 (绑定 OJ config id=4)
 * 2. create-oj-contests → 真调 DJ /api/v4/contests POST
 * 3. generate-accounts (本地账号生成，断言 generated_count > 0)
 * 4. push-to-oj → 轮询 push-status 到 completed（单次读取是假绿）
 * 5. verify-push → 真调 DJ GET，断言 issues 为空（防幻影推送 D2）
 * 6. 状态机 3 步：preparing → running → finished → archived
 * 7. cleanup → 真调 DJ DELETE，断言 status 非 null/idle
 * 8. m4 字段验证：cleanup 返回 status/deleted/failed (不是 ok/message)
 * 9. cleanup-status → 轮询到 completed
 * 10. 清理测试数据
 */
const BASE = 'http://localhost:8800'

const results = []
function log(name, ok, detail = '') {
  results.push({ name, ok, detail })
  console.log(`${ok ? '✅' : '❌'} ${name}${detail ? ' — ' + detail : ''}`)
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

/** 轮询 push-status 直到 status=completed（异步任务，单次读取恒为 pending 属假绿）。 */
async function waitForPushComplete(authFetch, contestId, timeoutSec = 60) {
  const deadline = Date.now() + timeoutSec * 1000
  let last = {}
  while (Date.now() < deadline) {
    const res = await authFetch(
      `${BASE}/api/contests/${contestId}/push-status?account_type=contest`).catch(() => null)
    if (res && res.ok) {
      last = await res.json().catch(() => ({}))
      if (last.status === 'completed') return last
    }
    await sleep(1000)
  }
  return last
}

/** 轮询任意 GET 端点直到 predicate(data) 为真。 */
async function waitForStatus(authFetch, url, predicate, timeoutSec = 30) {
  const deadline = Date.now() + timeoutSec * 1000
  let last = null
  while (Date.now() < deadline) {
    const res = await authFetch(url).catch(() => null)
    if (res && res.ok) {
      last = await res.json().catch(() => null)
      if (predicate(last)) return last
    }
    await sleep(1000)
  }
  return last
}

async function run() {
  const ts = Date.now()
  const contestName = `e2e-lifecycle-${ts}`

  // 1. 登录
  const loginRes = await fetch(`${BASE}/api/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'admin', password: 'contesthelper-admin-2026' }),
  })
  const cookies = loginRes.headers.get('set-cookie') || ''
  if (!loginRes.ok) {
    log('login', false, `status=${loginRes.status}`)
    return
  }
  log('login admin', true)

  const authCookie = cookies.split(';')[0]

  const authFetch = (url, options = {}) => {
    return fetch(url, {
      ...options,
      headers: {
        ...options.headers,
        Cookie: authCookie,
        'Content-Type': 'application/json',
      },
    })
  }

  // 2. 创建比赛（绑定 OJ config id=4 = 本地DOMjudge）
  const createRes = await authFetch(`${BASE}/api/contests/`, {
    method: 'POST',
    body: JSON.stringify({
      name: contestName,
      prefix: 'T',
      form_id: 4,
      oj_config_id: 4,    // ← 本地DOMjudge (dj-domserver:12345)
      room_ids: [315],
      group_mappings: [],
      start_time: '2026-12-01 09:00:00',
      duration: '5:00',
    }),
  })
  const contestData = await createRes.json()
  const contestId = contestData.id
  log('create contest (oj_config_id=4)', createRes.ok && !!contestId, `id=${contestId} status=${contestData.status}`)

  if (!contestId) {
    console.error('Cannot proceed without contest id. Body:', contestData)
    return
  }

  // 3. create-oj-contests → 真调 mock DJ
  const syncRes = await authFetch(`${BASE}/api/contests/${contestId}/create-oj-contests`, {
    method: 'POST',
  })
  const syncData = await syncRes.json()
  const ojContestId = syncData.contest
  log('create-oj-contests → 本地DJ', syncRes.ok && !!ojContestId && syncData.errors.length === 0, `oj_contest_id=${ojContestId} errors=${JSON.stringify(syncData.errors)}`)

  // 4. generate-accounts (后端：纯账号生成)
  const genRes = await authFetch(`${BASE}/api/contests/${contestId}/generate-accounts`, {
    method: 'POST',
  })
  const genData = await genRes.json().catch(() => ({}))
  log('generate-accounts', genRes.ok, `errors=${genData.errors?.length || 0} count=${genData.count || 0}`)
  // 只断言 HTTP 200 会漏"报 success 但实际没生成账号"这类 bug（Round 8 BUG 家族）：
  // 字段名 generated_count，contest+warmup 两类账号。
  const genCount = genData.generated_count ?? 0
  log('generate-accounts 生成了账号', genRes.ok && genCount > 0,
    `generated_count=${genCount}`)

  // 5. push-to-oj → 轮询 push-status 直到 completed
  // 旧版只读一次 push-status 就断言 'status' in psData —— 异步任务初始就是
  // pending/空对象，断言恒真，完全没验证 push 是否真的成功。必须轮询。
  const pushRes = await authFetch(
    `${BASE}/api/contests/${contestId}/push-to-oj?account_type=contest`, { method: 'POST' })
  const pushData = await pushRes.json().catch(() => ({}))
  log('push-to-oj 启动', pushRes.ok && pushData.ok === true, `msg=${pushData.message || pushData.detail || ''}`)

  const poll = await waitForPushComplete(authFetch, contestId, 60)
  log('push-status 轮询到 completed', poll.status === 'completed',
    `status=${poll.status} success=${poll.success} failed=${poll.failed}`)
  log('push 无失败账号', poll.failed === 0 && Array.isArray(poll.errors) && poll.errors.length === 0,
    `success=${poll.success} failed=${poll.failed} errors=${JSON.stringify(poll.errors || [])}`)
  log('push success+failed == total', (poll.success + poll.failed) === poll.total,
    `${poll.success}+${poll.failed} vs total=${poll.total}`)

  // 6. verify-push → 真调本地DJ GET
  const verRes = await authFetch(`${BASE}/api/contests/${contestId}/verify-push?account_type=contest`)
  const verData = await verRes.json()
  log('verify-push returns issues array', verRes.ok && Array.isArray(verData.issues), `keys=${Object.keys(verData).join(',')}`)
  // 防幻影推送：本地 success 必须等于 DJ 端实际 team 数（Round 8 D2 回归断言）
  log('verify-push 无不一致账号', verRes.ok && (verData.issues || []).length === 0,
    `consistent=${verData.consistent} issues=${(verData.issues || []).length}`)

  // 7. archive (状态机：preparing → running → finished → archived)
  const step1 = await authFetch(`${BASE}/api/contests/${contestId}/status`, {
    method: 'PUT',
    body: JSON.stringify({ status: 'running' }),
  })
  const step2 = await authFetch(`${BASE}/api/contests/${contestId}/status`, {
    method: 'PUT',
    body: JSON.stringify({ status: 'finished' }),
  })
  const step3 = await authFetch(`${BASE}/api/contests/${contestId}/status`, {
    method: 'PUT',
    body: JSON.stringify({ status: 'archived' }),
  })
  const step3Data = await step3.json().catch(() => ({}))
  log('state machine: preparing→running→finished→archived', step1.ok && step2.ok && step3.ok && step3Data.status === 'archived', `final=${step3Data.status}`)

  // 8. cleanup → 真调 mock DJ DELETE
  const cleanupRes = await authFetch(`${BASE}/api/contests/${contestId}/cleanup`, {
    method: 'POST',
  })
  const cleanupData = await cleanupRes.json()
  // m4 修复后字段：必须有 status/deleted/failed；不应有 ok/message。
  // 注意：不能只用 `'status' in cleanupData` —— cleanupContest 即使出错也会返回
  // 这些键（status=null），"键存在"不等于"清理真的启动了"。必须断值非空且非 idle。
  const hasM4Fields = 'status' in cleanupData && 'deleted' in cleanupData && 'failed' in cleanupData
  const cleanupStarted = cleanupData.status != null && cleanupData.status !== 'idle'
  const lacksOldFields = !('ok' in cleanupData) && !('message' in cleanupData)
  log('cleanup m4 fields (no ok/message)', hasM4Fields && lacksOldFields, `keys=${Object.keys(cleanupData).sort().join(',')}`)
  log('cleanup 真的启动了（非 null/idle）', cleanupRes.ok && cleanupStarted,
    `status=${cleanupData.status} deleted=${cleanupData.deleted}`)

  // 9. cleanup-status
  const csRes = await authFetch(`${BASE}/api/contests/${contestId}/cleanup-status`)
  const csData = await csRes.json().catch(() => ({}))
  log('cleanup-status returns matching status', csRes.ok, `keys=${Object.keys(csData).sort().join(',')}`)
  // 轮询到终态再断言 completed —— cleanup 是异步任务，立即读可能是 running
  const csFinal = await waitForStatus(authFetch, `${BASE}/api/contests/${contestId}/cleanup-status`,
    (d) => d && d.status === 'completed', 30)
  log('cleanup 跑到 completed', csFinal && csFinal.status === 'completed',
    `status=${csFinal && csFinal.status} deleted=${csFinal && csFinal.deleted}`)

  // 10. 清理测试数据
  await authFetch(`${BASE}/api/contests/${contestId}`, { method: 'DELETE' })
  log('cleanup test contest', true)

  console.log('\n=== E2E 结果 ===')
  const passed = results.filter((r) => r.ok).length
  console.log(`${passed}/${results.length} 通过`)
  console.log(passed === results.length ? '✅ ALL PASS' : '❌ FAILED')
  process.exit(passed === results.length ? 0 : 1)
}

run().catch((e) => {
  console.error('Fatal:', e)
  process.exit(1)
})
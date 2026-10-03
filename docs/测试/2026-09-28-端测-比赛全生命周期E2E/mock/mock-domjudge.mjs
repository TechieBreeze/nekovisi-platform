/**
 * Mock DOMjudge HTTP API server for E2E 测试。
 * 跑在 host:18080，OJ config base_url 指向 http://172.18.0.1:18080
 * 让 nekovisi-backend 容器能调通（容器内 172.18.0.1 是 host gateway）。
 *
 * 实现 DJ API v4 子集：
 * - POST /api/v4/contests 创建比赛
 * - GET  /api/v4/contests 列表
 * - DELETE /api/v4/contests/{id}
 * - POST /api/v4/users 批量创建账号
 * - POST /api/v4/teams 批量创建队伍
 * - DELETE /api/v4/users/{id} / /api/v4/teams/{id}
 * - GET /api/v4/teams?contest_id={id} verify push
 *
 * 接受任意 username/password（无认证）— 测试场景不需要真实 DJ auth
 */
import http from 'node:http'
import { URL } from 'node:url'

const PORT = 18080

const state = {
  contests: new Map(),      // id -> {id, name, start_time, duration}
  users: new Map(),         // id -> {id, username, password, role, contest_id}
  teams: new Map(),         // id -> {id, name, contest_id, user_ids[]}
  organizations: new Map(), // id -> {id, affilid, name}  （verify-push 会读）
  nextContestId: 1,
  nextUserId: 1,
  nextTeamId: 1,
  nextOrgId: 1,
}

function jsonResponse(res, status, body) {
  res.writeHead(status, { 'Content-Type': 'application/json' })
  res.end(JSON.stringify(body))
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    let data = ''
    req.on('data', (chunk) => data += chunk)
    req.on('end', () => resolve(data ? JSON.parse(data) : {}))
    req.on('error', reject)
  })
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://localhost:${PORT}`)
  const path = url.pathname
  const method = req.method

  console.log(`[mock-dj] ${method} ${path}`)

  // Health
  if (path === '/api/v4/health' || path === '/api/v4/') {
    return jsonResponse(res, 200, { status: 'ok', domjudge: 'mock' })
  }

  // /api/v4/contests
  if (path === '/api/v4/contests' && method === 'POST') {
    const body = await readBody(req)
    const id = state.nextContestId++
    const contest = { id, ...body, created_at: new Date().toISOString() }
    state.contests.set(String(id), contest)
    return jsonResponse(res, 200, contest)
  }
  if (path === '/api/v4/contests' && method === 'GET') {
    return jsonResponse(res, 200, Array.from(state.contests.values()))
  }

  // /api/v4/contests/{id}
  const contestMatch = path.match(/^\/api\/v4\/contests\/(\d+)$/)
  if (contestMatch && method === 'DELETE') {
    const id = contestMatch[1]
    state.contests.delete(id)
    return jsonResponse(res, 204, {})
  }
  if (contestMatch && method === 'GET') {
    const contest = state.contests.get(contestMatch[1])
    if (!contest) return jsonResponse(res, 404, { error: 'not found' })
    return jsonResponse(res, 200, contest)
  }

  // /api/v4/users
  if (path === '/api/v4/users' && method === 'POST') {
    const body = await readBody(req)
    const id = state.nextUserId++
    const user = { id: String(id), ...body }
    state.users.set(String(id), user)
    return jsonResponse(res, 200, user)
  }
  if (path === '/api/v4/users' && method === 'GET') {
    return jsonResponse(res, 200, Array.from(state.users.values()))
  }

  // /api/v4/users/{id}
  const userMatch = path.match(/^\/api\/v4\/users\/(\d+)$/)
  if (userMatch && method === 'DELETE') {
    state.users.delete(userMatch[1])
    return jsonResponse(res, 204, {})
  }

  // /api/v4/teams
  if (path === '/api/v4/teams' && method === 'POST') {
    const body = await readBody(req)
    const id = state.nextTeamId++
    const team = { id: String(id), ...body }
    state.teams.set(String(id), team)
    return jsonResponse(res, 200, team)
  }
  if (path === '/api/v4/teams' && method === 'GET') {
    return jsonResponse(res, 200, Array.from(state.teams.values()))
  }

  // /api/v4/teams/{id}
  const teamMatch = path.match(/^\/api\/v4\/teams\/(\d+)$/)
  if (teamMatch && method === 'DELETE') {
    state.teams.delete(teamMatch[1])
    return jsonResponse(res, 204, {})
  }

  // /api/v4/organizations
  // PushVerifyService.verifyPushStatus 会同时 GET teams + users + organizations，
  // 任一非 200 就走 errorResult() 返回带 1 条 issue 的结果 → E2E 断言 issues 为空必红。
  // 该路由是 mock fallback 改 404 后必须补的（否则等于把 E2E 改坏）。
  if (path === '/api/v4/organizations' && method === 'GET') {
    return jsonResponse(res, 200, Array.from(state.organizations.values()))
  }
  if (path === '/api/v4/organizations' && method === 'POST') {
    const body = await readBody(req)
    const id = state.nextOrgId++
    const org = { id: String(id), affilid: id, ...body }
    state.organizations.set(String(id), org)
    return jsonResponse(res, 200, org)
  }

  // Fallback：未注册的路径必须显式失败。
  // 返 200 会让"后端打错路径"这类 bug 静默通过 —— 后端拿到 200 就认为调用成功，
  // 下游 verify-push 查不到 team，E2E 报"假绿"。真实 DJ 对未知路径返 404。
  console.warn(`[mock-dj] ⚠️  未注册路径 ${method} ${path} —— 返回 404（如为预期行为请在上面的路由表补白名单）`)
  jsonResponse(res, 404, {
    error: 'mock path not registered',
    code: 404,
    message: `Mock DOMjudge has no route for ${method} ${path}`,
    path,
    method,
  })
})

server.listen(PORT, '0.0.0.0', () => {
  console.log(`[mock-dj] listening on 0.0.0.0:${PORT}`)
  // Self-test
  setTimeout(async () => {
    try {
      const r = await fetch(`http://localhost:${PORT}/api/v4/health`)
      const j = await r.json()
      console.log('[mock-dj] health:', j)
    } catch (e) {
      console.error('[mock-dj] self-test failed:', e.message)
    }
  }, 500)
})
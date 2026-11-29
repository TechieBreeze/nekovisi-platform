/**
 * 统一滚榜数据格式（rollboard/1）规整、校验与旧版 Resolver 快照自动兼容适配器。
 * 严格对齐 RollBoard Studio `lib/schema.js`。
 */
import type {
  LegacyProblemResult,
  LegacyResolverContestData,
  RollboardCell,
  RollboardData,
  RollboardMeta,
  RollboardProblem,
  RollboardSubmission,
  RollboardTeam,
} from '@/types/rollcall'

export const SCHEMA = 'rollboard/1' as const

export const NO_PENALTY_VERDICTS = new Set([
  'CE', 'PE', 'SE', 'IR', 'SV', 'DQ', 'PENDING', 'JE', 'NO',
])

export function num(v: unknown, d: number): number
export function num(v: unknown, d: null): number | null
export function num(v: unknown, d: number | null): number | null
export function num(v: unknown, d: number | null): number | null {
  if (v === null || v === undefined || v === '') return d
  const n = Number(v)
  return Number.isFinite(n) ? n : d
}

export function str(v: unknown, d = ''): string {
  return v === null || v === undefined || v === '' ? d : String(v)
}

export function bool(v: unknown): boolean {
  return v === true || v === 1 || v === 'true' || v === '1'
}

function pick(o: unknown, keys: string[], d: unknown = undefined): unknown {
  if (!o || typeof o !== 'object') return d
  const rec = o as Record<string, unknown>
  for (const k of keys) {
    if (rec[k] !== undefined && rec[k] !== null && rec[k] !== '') return rec[k]
  }
  return d
}

export function clone<T>(o: T): T {
  return JSON.parse(JSON.stringify(o))
}

/** 把 "5:00:00.000" / "1:00:00" / 300 / "300" 解析成秒 */
export function parseDuration(v: unknown): number | null {
  if (v === null || v === undefined || v === '') return null
  if (typeof v === 'number') return Number.isFinite(v) ? v : null
  const s = String(v).trim()
  if (/^-?\d+(\.\d+)?$/.test(s)) return Number(s)
  const m = /^(-)?(\d+):([0-5]?\d):([0-5]?\d(?:\.\d+)?)$/.exec(s)
  if (!m) return null
  const sign = m[1] ? -1 : 1
  return sign * (Number(m[2]) * 3600 + Number(m[3]) * 60 + Number(m[4]))
}

export function toEpoch(v: unknown): number | null {
  if (v === null || v === undefined || v === '') return null
  if (v instanceof Date) return v.getTime()
  if (typeof v === 'number') return v > 1e12 ? v : v * 1000
  const s = String(v).trim()
  const m = /^(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})[T ](\d{1,2}):(\d{2}):(\d{2})(?:\.(\d{1,3}))?\s*(Z|[+-]\d{2}:?\d{2})?$/i.exec(s)
  if (m) {
    const y = +m[1], mo = +m[2], d = +m[3], h = +m[4], mi = +m[5], se = +m[6]
    const ms = m[7] ? +m[7].padEnd(3, '0') : 0
    const base = Date.UTC(y, mo - 1, d, h, mi, se, ms)
    const off = m[8]
    if (!off || off.toUpperCase() === 'Z') return base
    const om = /^([+-])(\d{2}):?(\d{2})$/.exec(off)
    if (om) {
      const delta = (Number(om[2]) * 60 + Number(om[3])) * 60000 * (om[1] === '-' ? -1 : 1)
      return base - delta
    }
    return base
  }
  const t = Date.parse(s.replace(/-/g, '/'))
  return Number.isNaN(t) ? null : t
}

export function toRelSeconds(v: unknown, startEpoch: number | null): number | null {
  if (typeof v === 'number' && Number.isFinite(v)) return v
  if (v === null || v === undefined || v === '') return null
  const s = String(v).trim()
  if (/^-?\d+:\d{2}:\d{2}(?:\.\d+)?$/.test(s)) return parseDuration(s)
  if (/^-?\d+(\.\d+)?$/.test(s)) return Number(s)
  const epoch = toEpoch(s)
  if (epoch === null || startEpoch === null || startEpoch === undefined) return null
  return (epoch - startEpoch) / 1000
}

export function normalizeVerdict(v: unknown): string {
  if (v === null || v === undefined) return 'PENDING'
  if (typeof v === 'number') return v === 0 ? 'AC' : 'WA'
  const s = String(v).trim().toUpperCase().replace(/[\s-]+/g, '_')
  const aliases: Record<string, string> = {
    ACCEPTED: 'AC', CORRECT: 'AC', OK: 'AC', AC: 'AC', '0': 'AC',
    WRONG_ANSWER: 'WA', WA: 'WA',
    TIME_LIMIT_EXCEEDED: 'TLE', TIMELIMIT: 'TLE', TLE: 'TLE',
    MEMORY_LIMIT_EXCEEDED: 'MLE', MLE: 'MLE',
    RUNTIME_ERROR: 'RE', RUN_ERROR: 'RE', RTE: 'RE', RE: 'RE',
    OUTPUT_LIMIT_EXCEEDED: 'OLE', OLE: 'OLE',
    COMPILE_ERROR: 'CE', COMPILER_ERROR: 'CE', CE: 'CE',
    PRESENTATION_ERROR: 'PE', PE: 'PE',
    NO_OUTPUT: 'NO', NO: 'NO',
    SYSTEM_ERROR: 'SE', SE: 'SE',
    PENDING: 'PENDING', WAITING: 'PENDING', JUDGING: 'PENDING', NULL: 'PENDING',
  }
  return aliases[s] || s.slice(0, 12)
}

export function slug(s: unknown): string {
  return String(s || '')
    .trim().toLowerCase()
    .replace(/[\s/\\:*?"<>|]+/g, '-')
    .replace(/[^\w\u4e00-\u9fa5-]/g, '')
    .replace(/-+/g, '-')
    .replace(/^-|-$/g, '')
    .slice(0, 80) || 'contest'
}

export function labelOf(i: number): string {
  let s = ''
  let n = i + 1
  while (n > 0) {
    const r = (n - 1) % 26
    s = String.fromCharCode(65 + r) + s
    n = Math.floor((n - 1) / 26)
  }
  return s
}

function cellFrom(c: unknown): RollboardCell {
  const rec = (c && typeof c === 'object') ? (c as Record<string, unknown>) : {}
  const solved = bool(pick(rec, ['solved', 'isAccepted'], false))
  const secondsValue = pick(rec, ['solveSec', 'solve_sec', 'acceptedTime'], null)
  const solveSecRaw = secondsValue === null ? pick(rec, ['time'], null) : secondsValue
  let solveSec = parseDuration(solveSecRaw)
  if (secondsValue === null && solveSec !== null && !String(solveSecRaw).includes(':')) {
    solveSec *= 60
  }
  const nonPenalty = num(pick(rec, ['nonPenalty', 'non_penalty'], 0), 0)
  const lastFailVerdict = str(pick(rec, ['lastFailVerdict', 'last_fail_verdict'], ''), '')
  return {
    attempts: num(pick(rec, ['attempts', 'num_judged', 'submitCount', 'tries'], 0), 0),
    nonPenalty,
    lastFailVerdict,
    pending: num(pick(rec, ['pending', 'num_pending'], 0), 0),
    solved,
    solveSec: solved ? (solveSec === null ? 0 : solveSec) : null,
    firstBlood: bool(pick(rec, ['firstBlood', 'first_blood'], false)),
  }
}

function isLegacyResolverData(raw: unknown): raw is LegacyResolverContestData {
  if (!raw || typeof raw !== 'object') return false
  const r = raw as Record<string, unknown>
  return r.schema !== SCHEMA && typeof r.results === 'object' && r.results !== null && Array.isArray(r.pending)
}

/** 把旧版 ResolverContestData 无损转换为 canonical rollboard/1 */
export function convertLegacyResolverData(legacy: LegacyResolverContestData): RollboardData {
  const penaltyMin = num(legacy.contest?.penaltyTime, 20)
  const durationSec = Math.max(60, num(legacy.contest?.duration, 300) * 60)
  const problems: RollboardProblem[] = (legacy.problems || []).map((lbl) => ({
    id: String(lbl),
    label: String(lbl),
    name: String(lbl),
    color: '',
  }))
  const teams: RollboardTeam[] = (legacy.teams || []).map((t) => ({
    id: String(t.id),
    name: String(t.name || t.id),
    org: String(t.org || ''),
    orgShort: String(t.label || ''),
    logo: '',
    group: String(t.group || ''),
    starred: false,
    hidden: false,
  }))

  const frozen: Record<string, Record<string, RollboardCell>> = {}
  for (const t of teams) {
    const row: Record<string, RollboardCell> = {}
    const legacyRow = legacy.results?.[t.id] || {}
    for (const p of problems) {
      const cell: LegacyProblemResult = legacyRow[p.id] ?? null
      if (!cell) {
        row[p.id] = {
          attempts: 0, nonPenalty: 0, lastFailVerdict: '', pending: 0,
          solved: false, solveSec: null, firstBlood: false,
        }
      } else if (cell.status === 'SOLVED') {
        const wrong = Math.max(0, (cell.attempts || 1) - 1)
        row[p.id] = {
          attempts: wrong, nonPenalty: 0, lastFailVerdict: '', pending: 0,
          solved: true, solveSec: Math.max(0, Math.round((cell.time || 0) * 60)),
          firstBlood: !!cell.fts,
        }
      } else if (cell.status === 'FAILED') {
        row[p.id] = {
          attempts: Math.max(0, cell.attempts || 0), nonPenalty: 0, lastFailVerdict: 'WA',
          pending: 0, solved: false, solveSec: null, firstBlood: false,
        }
      } else {
        // PENDING: 封榜前的失败次数由 pending 队列反推（避免重复计罚）
        row[p.id] = {
          attempts: 0, nonPenalty: 0, lastFailVerdict: '', pending: 0,
          solved: false, solveSec: null, firstBlood: false,
        }
      }
    }
    frozen[t.id] = row
  }

  // 按 (team, problem) 分组 pending，推导封榜前的 attempts 差值
  const pendingByCell = new Map<string, LegacyResolverContestData['pending']>()
  for (const item of legacy.pending || []) {
    const key = `${item.team}\u0000${item.problem}`
    const list = pendingByCell.get(key) || []
    list.push(item)
    pendingByCell.set(key, list)
  }

  const submissions: RollboardSubmission[] = []
  let seq = 1
  for (const [key, list] of pendingByCell) {
    const [tid, pid] = key.split('\u0000')
    const fCell = frozen[tid]?.[pid]
    if (!fCell || fCell.solved) continue
    list.sort((a, b) => (a.attempts - b.attempts) || (a.time - b.time))
    const firstAttempt = list[0]?.attempts ?? 1
    // 如果封榜前已经有失败尝试，attempts 起始值大于 1
    fCell.attempts = Math.max(0, firstAttempt - 1)
    fCell.pending = list.length
    for (const item of list) {
      submissions.push({
        id: `legacy-${seq++}`,
        teamId: tid,
        problemId: pid,
        timeSec: Math.max(0, Math.round((item.time || 0) * 60)),
        verdict: item.solved ? 'AC' : 'WA',
        penalty: !item.solved,
        pendingAtFreeze: true,
      })
    }
  }

  let gold = 0, silver = 0, bronze = 0
  let medalsByTeam: Record<string, 'gold' | 'silver' | 'bronze' | null> | undefined
  if (legacy.medals && typeof legacy.medals === 'object') {
    medalsByTeam = {}
    for (const [tid, m] of Object.entries(legacy.medals)) {
      medalsByTeam[tid] = m ?? null
      if (m === 'gold') gold++
      else if (m === 'silver') silver++
      else if (m === 'bronze') bronze++
    }
  } else {
    gold = Math.min(4, Math.max(1, Math.floor(teams.length * 0.1)))
    silver = Math.min(6, Math.max(1, Math.floor(teams.length * 0.2)))
    bronze = Math.min(8, Math.max(1, Math.floor(teams.length * 0.3)))
  }

  const minSubSec = submissions.length ? Math.min(...submissions.map((s) => s.timeSec)) : durationSec
  const freezeEnabled = submissions.length > 0
  const freezeSec = freezeEnabled ? Math.min(minSubSec, Math.max(0, durationSec - 3600)) : durationSec

  return {
    schema: SCHEMA,
    meta: {
      id: slug(legacy.contest?.name || 'contest'),
      title: legacy.contest?.name || '滚榜',
      subtitle: legacy.contest?.subtitle || '',
      sourceType: 'nekovisi-legacy',
      sourceName: 'ContestHelper',
      contestId: '',
      startTime: '',
      endTime: '',
      freezeTime: '',
      durationSec,
      freezeSec,
      freezeEnabled,
      penaltyMin,
      medals: { gold, silver, bronze },
      medalsByTeam,
      awardPolicyVersion: medalsByTeam ? 2 : 1,
    },
    problems,
    teams,
    frozen,
    submissions,
  }
}

/** 把 rollboard/1 或旧版 Resolver 快照规整为标准 RollboardData */
export function normalize(raw: unknown): RollboardData {
  if (isLegacyResolverData(raw)) {
    return convertLegacyResolverData(raw)
  }
  const warnings: string[] = []
  if (!raw || typeof raw !== 'object') throw new Error('数据不是合法的 JSON 对象')
  const r = raw as Record<string, unknown>
  const meta0 = (r.meta || r.info || {}) as Record<string, unknown>
  const title = str(pick(r, ['title', 'name']) || pick(meta0, ['title', 'name', 'formal_name']), '未命名比赛')

  const problems0 = (r.problems || r.problemList || meta0.problems || []) as unknown
  const problemArr = Array.isArray(problems0)
    ? problems0
    : (problems0 && typeof problems0 === 'object'
        ? Object.entries(problems0 as Record<string, Record<string, unknown>>).map(([k, v]) => ({ id: k, ...v }))
        : [])
  const problems: RollboardProblem[] = problemArr.map((p, i) => {
    if (typeof p === 'string') return { id: p, label: p, name: p, color: '' }
    const id = str(pick(p, ['id', 'label', 'short_name', 'displayId', 'alphabetId']), labelOf(i))
    return {
      id,
      label: str(pick(p, ['label', 'short_name', 'displayId', 'alphabetId']), id),
      name: str(pick(p, ['name', 'title', 'formal_name']), id),
      color: str(pick(p, ['color', 'rgb', 'balloonColor']), ''),
    }
  })
  if (!problems.length) warnings.push('题目列表为空')

  const teams0 = (r.teams || r.teamList || []) as unknown
  const teamArr = Array.isArray(teams0)
    ? teams0
    : (teams0 && typeof teams0 === 'object'
        ? Object.entries(teams0 as Record<string, Record<string, unknown>>).map(([k, v]) => ({ id: k, ...v }))
        : [])
  const teams: RollboardTeam[] = teamArr
    .map((t) => {
      if (typeof t === 'string') {
        return { id: t, name: t, org: '', orgShort: '', logo: '', group: '', starred: false, hidden: false }
      }
      const id = str(pick(t, ['id', 'uid', 'team_id', 'teamId']), '')
      return {
        id,
        name: str(pick(t, ['name', 'display_name', 'nickname', 'realname', 'username', 'label']), id || '队伍'),
        org: str(pick(t, ['org', 'organization', 'affiliation', 'school', 'teamSchool']), ''),
        orgShort: str(pick(t, ['orgShort', 'org_short', 'shortname', 'shortName']), ''),
        logo: str(pick(t, ['logo', 'orgLogo', 'org_logo', 'avatar']), ''),
        group: str(pick(t, ['group', 'category', 'groupName']), ''),
        starred: bool(pick(t, ['starred', 'star', 'unofficial', 'isStar'], false)),
        hidden: bool(pick(t, ['hidden', 'invisible'], false)),
      }
    })
    .filter((t) => t.id !== '')
  if (!teams.length) warnings.push('队伍列表为空')

  const penaltyMin = num(pick(meta0, ['penaltyMin', 'penalty_time', 'penaltyTime']), 20)
  let durationSec = num(pick(meta0, ['durationSec', 'duration_seconds']), null)
  if (durationSec === null) durationSec = parseDuration(pick(meta0, ['duration', 'durationStr'], null))
  let freezeSec = num(pick(meta0, ['freezeSec', 'freeze_seconds']), null)
  if (freezeSec === null) freezeSec = parseDuration(pick(meta0, ['freezeDuration', 'freeze'], null))
  const startEpoch = toEpoch(pick(meta0, ['startTime', 'start_time', 'start'], null))
  const medals0 = (meta0.medals || r.medals || {}) as Record<string, unknown>

  const frozen: Record<string, Record<string, RollboardCell>> = {}
  const f0 = (r.frozen || r.frozenState || r.cells || {}) as unknown
  if (Array.isArray(f0)) {
    for (const c of f0) {
      const tid = str(pick(c, ['teamId', 'team_id', 'uid']), '')
      const pid = str(pick(c, ['problemId', 'problem_id', 'displayId', 'label']), '')
      if (!tid || !pid) continue
      if (!frozen[tid]) frozen[tid] = {}
      frozen[tid][pid] = cellFrom(c)
    }
  } else if (f0 && typeof f0 === 'object') {
    for (const [tid, row] of Object.entries(f0 as Record<string, Record<string, unknown>>)) {
      frozen[tid] = {}
      for (const [pid, c] of Object.entries(row || {})) {
        frozen[tid][pid] = cellFrom(c)
      }
    }
  }

  const subs0 = (r.submissions || r.submitList || []) as unknown
  const submissions: RollboardSubmission[] = (Array.isArray(subs0) ? subs0 : [])
    .map((s, i) => {
      const timeSec = num(
        pick(s, ['timeSec', 'time_sec', 'contestTimeSec', 'relativeTime']),
        toRelSeconds(pick(s, ['contest_time', 'contestTime', 'time', 'submitTime', 'submit_time'], null), startEpoch),
      )
      const verdict = normalizeVerdict(pick(s, ['verdict', 'result', 'status', 'resultId'], 'PENDING'))
      const explicitPenalty = pick(s, ['penalty'], null)
      return {
        id: str(pick(s, ['id', 'submitId', 'submit_id', 'submission_id']), 's' + i),
        teamId: str(pick(s, ['teamId', 'team_id', 'uid', 'username']), ''),
        problemId: str(pick(s, ['problemId', 'problem_id', 'displayId', 'alphabetId', 'label']), ''),
        timeSec: timeSec === null || timeSec === undefined ? 0 : timeSec,
        verdict,
        penalty: explicitPenalty === null ? !NO_PENALTY_VERDICTS.has(verdict) : bool(explicitPenalty),
        pendingAtFreeze: bool(pick(s, ['pendingAtFreeze', 'pending_at_freeze'], false)),
      }
    })
    .filter((s) => s.teamId && s.problemId)

  let medalsByTeam: Record<string, 'gold' | 'silver' | 'bronze' | null> | undefined
  if (meta0.medalsByTeam && typeof meta0.medalsByTeam === 'object' && !Array.isArray(meta0.medalsByTeam)) {
    medalsByTeam = {}
    for (const [tid, v] of Object.entries(meta0.medalsByTeam as Record<string, unknown>)) {
      medalsByTeam[tid] = (v === 'gold' || v === 'silver' || v === 'bronze') ? v : null
    }
  }

  const meta: RollboardMeta = {
    id: str(pick(meta0, ['id', 'fileId']), slug(title)),
    title,
    subtitle: str(pick(meta0, ['subtitle']), ''),
    sourceType: str(pick(meta0, ['sourceType', 'source_type']), 'generic'),
    sourceName: str(pick(meta0, ['sourceName', 'source_name']), ''),
    sourceUrl: str(pick(meta0, ['sourceUrl', 'source_url', 'baseUrl']), ''),
    contestId: str(pick(meta0, ['contestId', 'contest_id', 'cid']), ''),
    startTime: str(pick(meta0, ['startTime', 'start_time', 'start']), ''),
    endTime: str(pick(meta0, ['endTime', 'end_time', 'end']), ''),
    freezeTime: str(pick(meta0, ['freezeTime', 'freeze_time', 'sealRankTime']), ''),
    durationSec: durationSec === null ? 18000 : durationSec,
    freezeSec: freezeSec === null ? (durationSec === null ? 14400 : Math.max(0, durationSec - 3600)) : freezeSec,
    freezeEnabled: meta0.freezeEnabled === undefined ? undefined : bool(meta0.freezeEnabled),
    penaltyMin,
    medals: {
      gold: num(pick(medals0, ['gold', 'g']), 0),
      silver: num(pick(medals0, ['silver', 's']), 0),
      bronze: num(pick(medals0, ['bronze', 'b']), 0),
    },
    medalsByTeam,
    groups: Array.isArray(meta0.groups) ? (meta0.groups as unknown[]).map((x) => String(x)) : undefined,
    awardPolicyVersion: num(meta0.awardPolicyVersion, null) ?? undefined,
    medalConfig: (meta0.medalConfig && typeof meta0.medalConfig === 'object')
      ? (meta0.medalConfig as Record<string, unknown>) : undefined,
    fetchedAt: str(pick(meta0, ['fetchedAt']), ''),
    note: str(pick(meta0, ['note']), ''),
  }

  return { schema: SCHEMA, meta, problems, teams, frozen, submissions, __warnings: warnings }
}

export function validate(data: RollboardData | null | undefined): {
  ok: boolean
  errors: string[]
  warnings: string[]
} {
  const errors: string[] = []
  const warnings: string[] = []
  if (!data || data.schema !== SCHEMA) errors.push('schema 必须是 ' + SCHEMA)
  if (!data || !Array.isArray(data.problems) || !data.problems.length) errors.push('problems 不能为空')
  if (!data || !Array.isArray(data.teams) || !data.teams.length) errors.push('teams 不能为空')
  if (!data || !Array.isArray(data.submissions)) errors.push('submissions 必须是数组')
  if (data && data.problems && data.teams) {
    const pids = new Set(data.problems.map((p) => p.id))
    const tids = new Set(data.teams.map((t) => t.id))
    if (pids.size !== data.problems.length) errors.push('题目 id 重复')
    if (tids.size !== data.teams.length) errors.push('队伍 id 重复')
    const bad = (data.submissions || []).filter((s) => !tids.has(s.teamId) || !pids.has(s.problemId))
    if (bad.length) warnings.push(`${bad.length} 条提交的队伍/题目不在名单中，已忽略`)
    if (!(data.submissions || []).length) warnings.push('没有待揭示的提交，滚榜将只有初始榜单')
  }
  return { ok: errors.length === 0, errors, warnings }
}

export function summarize(data: RollboardData | null | undefined) {
  const d = data || ({} as Partial<RollboardData>)
  const problemCount = (d.problems || []).length
  const teamCount = (d.teams || []).length
  const submissions = d.submissions || []
  const pairs = new Set(submissions.map((s) => `${s.teamId}\u0000${s.problemId}`))
  const acCount = submissions.filter((s) => s.verdict === 'AC').length
  return {
    problemCount,
    teamCount,
    pendingSubmissions: submissions.length,
    pendingCells: pairs.size,
    pendingAC: acCount,
    freezeSec: d.meta?.freezeSec || 0,
    durationSec: d.meta?.durationSec || 0,
  }
}

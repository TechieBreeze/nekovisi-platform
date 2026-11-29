/**
 * RollBoard 内置演示数据（rollboard/1 标准格式）。
 * 含 12 支高校代表队（触发内置校徽 + 开场高校巡礼）、8 道带气球色的赛题、
 * 封榜前/后一血、CE 非罚时失败、绝杀反超与打星队，供未指定 slot 时本地演示使用。
 */
import type { RollboardData } from '@/types/rollcall'

const c = (
  attempts = 0,
  solved = false,
  solveSec: number | null = null,
  extra: Partial<{ nonPenalty: number; lastFailVerdict: string; pending: number; firstBlood: boolean }> = {},
) => ({
  attempts,
  nonPenalty: extra.nonPenalty ?? 0,
  lastFailVerdict: extra.lastFailVerdict ?? '',
  pending: extra.pending ?? 0,
  solved,
  solveSec,
  firstBlood: extra.firstBlood ?? false,
})

export const DEMO_ROLLCALL_DATA: RollboardData = {
  schema: 'rollboard/1',
  meta: {
    id: 'demo-icpc-2026',
    title: '2026 华东高校程序设计邀请赛',
    subtitle: '示范赛 · RollBoard 演示',
    sourceType: 'demo',
    sourceName: '内置演示',
    contestId: 'demo',
    startTime: '2026-10-25T09:00:00+08:00',
    endTime: '2026-10-25T14:00:00+08:00',
    freezeTime: '2026-10-25T13:00:00+08:00',
    durationSec: 18000,
    freezeSec: 14400,
    freezeEnabled: true,
    penaltyMin: 20,
    medals: { gold: 2, silver: 3, bronze: 4 },
    awardPolicyVersion: 2,
  },
  problems: [
    { id: 'A', label: 'A', name: 'Warmup Echo', color: '#e11d48' },
    { id: 'B', label: 'B', name: 'Matrix Path', color: '#2563eb' },
    { id: 'C', label: 'C', name: 'String Folding', color: '#16a34a' },
    { id: 'D', label: 'D', name: 'Tree Centroid', color: '#eab308' },
    { id: 'E', label: 'E', name: 'Flow Network', color: '#9333ea' },
    { id: 'F', label: 'F', name: 'Geometry Cut', color: '#ea580c' },
    { id: 'G', label: 'G', name: 'Number Lattice', color: '#06b6d4' },
    { id: 'H', label: 'H', name: 'Final Boss', color: '#ec4899' },
  ],
  teams: [
    { id: 'T01', name: '镜月星河', org: '清华大学', group: '正式组', starred: false, hidden: false },
    { id: 'T02', name: '未名湖畔', org: '北京大学', group: '正式组', starred: false, hidden: false },
    { id: 'T03', name: '锦绣松江', org: '东华大学', group: '正式组', starred: false, hidden: false },
    { id: 'T04', name: '思源致远', org: '上海交通大学', group: '正式组', starred: false, hidden: false },
    { id: 'T05', name: '日月光华', org: '复旦大学', group: '正式组', starred: false, hidden: false },
    { id: 'T06', name: '求是潮汐', org: '浙江大学', group: '正式组', starred: false, hidden: false },
    { id: 'T07', name: '诚朴雄伟', org: '南京大学', group: '正式组', starred: false, hidden: false },
    { id: 'T08', name: '丽娃河风', org: '华东师范大学', group: '正式组', starred: false, hidden: false },
    { id: 'T09', name: '同舟共济', org: '同济大学', group: '正式组', starred: false, hidden: false },
    { id: 'T10', name: '红专并进', org: '中国科学技术大学', group: '正式组', starred: false, hidden: false },
    { id: 'T11', name: '珞珈樱花', org: '武汉大学', group: '打星组', starred: true, hidden: false },
    { id: 'T12', name: '清水河畔', org: '电子科技大学', group: '正式组', starred: false, hidden: false },
  ],
  frozen: {
    T01: { A: c(0, true, 480), B: c(0, true, 1260), C: c(1, true, 2700), D: c(0, true, 5400), E: c(0, true, 9600), F: c(0), G: c(0), H: c(0) },
    T02: { A: c(0, true, 420), B: c(1, true, 1680), C: c(0, true, 2400), D: c(0, true, 4800), E: c(0), F: c(0), G: c(0), H: c(0) },
    T03: { A: c(0, true, 540), B: c(0, true, 1140), C: c(0, true, 3000), D: c(1, true, 6300), E: c(0), F: c(0), G: c(0), H: c(0) },
    T04: { A: c(0, true, 600), B: c(0, true, 1500), C: c(0, true, 2880), D: c(0, true, 7200), E: c(0), F: c(0), G: c(0), H: c(0) },
    T05: { A: c(0, true, 660), B: c(0, true, 1800), C: c(1, true, 3600), D: c(0), E: c(0), F: c(0), G: c(0), H: c(0) },
    T06: { A: c(0, true, 720), B: c(0, true, 2100), C: c(0, true, 3900), D: c(0), E: c(0), F: c(0), G: c(0), H: c(0) },
    T07: { A: c(0, true, 840), B: c(1, true, 2400), C: c(0, true, 4500), D: c(0), E: c(0), F: c(0), G: c(0), H: c(0) },
    T08: { A: c(0, true, 900), B: c(0, true, 2700), C: c(0), D: c(0), E: c(0), F: c(0), G: c(0), H: c(0) },
    T09: { A: c(0, true, 960), B: c(0, true, 3120), C: c(0), D: c(0), E: c(0), F: c(0), G: c(0), H: c(0) },
    T10: { A: c(1, true, 1200), B: c(0, true, 3600), C: c(0), D: c(0), E: c(0), F: c(0), G: c(0), H: c(0) },
    T11: { A: c(0, true, 780), B: c(0, true, 2220), C: c(0, true, 4200), D: c(0), E: c(0), F: c(0), G: c(0), H: c(0) },
    T12: { A: c(0), B: c(0), C: c(0), D: c(0), E: c(0), F: c(0), G: c(0), H: c(0) },
  },
  submissions: [
    // T12 绝杀破零
    { id: 's1', teamId: 'T12', problemId: 'A', timeSec: 15000, verdict: 'CE', penalty: false, pendingAtFreeze: true },
    { id: 's2', teamId: 'T12', problemId: 'A', timeSec: 15300, verdict: 'AC', penalty: false, pendingAtFreeze: true },
    // T10 翻盘
    { id: 's3', teamId: 'T10', problemId: 'C', timeSec: 15120, verdict: 'WA', penalty: true, pendingAtFreeze: true },
    { id: 's4', teamId: 'T10', problemId: 'C', timeSec: 15600, verdict: 'AC', penalty: false, pendingAtFreeze: true },
    // T09 未通过
    { id: 's5', teamId: 'T09', problemId: 'C', timeSec: 15900, verdict: 'TLE', penalty: true, pendingAtFreeze: true },
    // T08 冲入铜牌
    { id: 's6', teamId: 'T08', problemId: 'C', timeSec: 15240, verdict: 'AC', penalty: false, pendingAtFreeze: true },
    { id: 's7', teamId: 'T08', problemId: 'D', timeSec: 16800, verdict: 'AC', penalty: false, pendingAtFreeze: true },
    // T06 冲银
    { id: 's8', teamId: 'T06', problemId: 'D', timeSec: 15480, verdict: 'AC', penalty: false, pendingAtFreeze: true },
    // T05 冲金
    { id: 's9', teamId: 'T05', problemId: 'D', timeSec: 15180, verdict: 'AC', penalty: false, pendingAtFreeze: true },
    { id: 's10', teamId: 'T05', problemId: 'E', timeSec: 16200, verdict: 'AC', penalty: false, pendingAtFreeze: true },
    // T03 东华大学绝杀夺冠 + F 题封榜后一血
    { id: 's11', teamId: 'T03', problemId: 'E', timeSec: 14760, verdict: 'AC', penalty: false, pendingAtFreeze: true },
    { id: 's12', teamId: 'T03', problemId: 'F', timeSec: 16500, verdict: 'AC', penalty: false, pendingAtFreeze: true },
    // T02 追平冲金
    { id: 's13', teamId: 'T02', problemId: 'E', timeSec: 15060, verdict: 'AC', penalty: false, pendingAtFreeze: true },
    { id: 's14', teamId: 'T02', problemId: 'F', timeSec: 17100, verdict: 'WA', penalty: true, pendingAtFreeze: true },
    // T01 封榜后错失 F
    { id: 's15', teamId: 'T01', problemId: 'F', timeSec: 17400, verdict: 'WA', penalty: true, pendingAtFreeze: true },
  ],
}

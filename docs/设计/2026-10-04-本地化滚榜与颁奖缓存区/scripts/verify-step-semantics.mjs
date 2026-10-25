#!/usr/bin/env node
/** Current semantic regressions run directly against the source and real kernel.
 * No generated bundle, Docker-exported slot or server login is required.
 */
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import path from 'node:path'

const here = path.dirname(fileURLToPath(import.meta.url))
const frontend = path.resolve(here, '../../../../project/frontend-vue')
const result = spawnSync(process.execPath, [
  path.join(frontend, 'node_modules/vitest/vitest.mjs'),
  'run', '--environment', 'happy-dom', '--pool=threads', '--maxWorkers=1',
  '--fsModuleCache', '--fsModuleCachePath=node_modules/.cache/vitest',
  'src/__tests__/rollcall-kernel.test.ts', 'src/__tests__/rollcall-playback.test.ts',
], { cwd: frontend, stdio: 'inherit' })
if (result.error) console.error(result.error.message)
process.exitCode = result.status ?? 1
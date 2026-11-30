<script setup lang="ts">
// 轻量零依赖 Canvas 礼花特效：双侧斜上发射 + 重力/阻力/3D 翻转飘落，粒子归零自动停帧
import { onBeforeUnmount, ref } from 'vue'

interface Particle {
  x: number
  y: number
  vx: number
  vy: number
  w: number
  h: number
  color: string
  rotation: number
  vRot: number
  tilt: number
  vTilt: number
  alpha: number
  life: number
  maxLife: number
}

const COLORS = ['#4f46e5', '#0ea5e9', '#f59e0b', '#f43f5e', '#10b981', '#8b5cf6']

const canvasRef = ref<HTMLCanvasElement | null>(null)
let particles: Particle[] = []
let rafId = 0
let lastTs = 0

function resizeCanvas(canvas: HTMLCanvasElement): { width: number; height: number; dpr: number } {
  const width = window.innerWidth
  const height = window.innerHeight
  const dpr = Math.min(window.devicePixelRatio || 1, 2)
  if (canvas.width !== Math.floor(width * dpr) || canvas.height !== Math.floor(height * dpr)) {
    canvas.width = Math.floor(width * dpr)
    canvas.height = Math.floor(height * dpr)
  }
  return { width, height, dpr }
}

function spawnCannon(originX: number, originY: number, angleCenter: number, spread: number, count: number) {
  for (let i = 0; i < count; i++) {
    const angle = angleCenter + (Math.random() - 0.5) * spread
    const speed = 580 + Math.random() * 520
    const ribbon = Math.random() > 0.35
    particles.push({
      x: originX + (Math.random() - 0.5) * 24,
      y: originY + (Math.random() - 0.5) * 16,
      vx: Math.cos(angle) * speed,
      vy: Math.sin(angle) * speed,
      w: ribbon ? 6 + Math.random() * 5 : 6 + Math.random() * 4,
      h: ribbon ? 11 + Math.random() * 7 : 6 + Math.random() * 4,
      color: COLORS[Math.floor(Math.random() * COLORS.length)]!,
      rotation: Math.random() * Math.PI * 2,
      vRot: (Math.random() - 0.5) * 9,
      tilt: Math.random() * Math.PI * 2,
      vTilt: 6 + Math.random() * 8,
      alpha: 1,
      life: 0,
      maxLife: 2.2 + Math.random() * 1.1,
    })
  }
}

function tick(now: number) {
  const canvas = canvasRef.value
  if (!canvas) {
    rafId = 0
    return
  }
  const ctx = canvas.getContext('2d')
  if (!ctx) {
    rafId = 0
    return
  }

  const dt = Math.min((now - lastTs) / 1000, 0.05)
  lastTs = now

  const { width, height, dpr } = resizeCanvas(canvas)
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  ctx.clearRect(0, 0, width, height)

  const gravity = 920
  const drag = Math.pow(0.985, dt * 60)

  const next: Particle[] = []
  for (let i = 0; i < particles.length; i++) {
    const p = particles[i]!
    p.life += dt
    if (p.life >= p.maxLife || p.y > height + 40) continue

    p.vx *= drag
    p.vy = p.vy * drag + gravity * dt
    p.x += p.vx * dt + Math.sin(p.tilt) * 18 * dt
    p.y += p.vy * dt
    p.rotation += p.vRot * dt
    p.tilt += p.vTilt * dt

    const fadeStart = p.maxLife * 0.65
    p.alpha = p.life > fadeStart ? Math.max(0, 1 - (p.life - fadeStart) / (p.maxLife - fadeStart)) : 1

    ctx.save()
    ctx.globalAlpha = p.alpha
    ctx.translate(p.x, p.y)
    ctx.rotate(p.rotation)
    ctx.scale(1, Math.cos(p.tilt) * 0.7 + 0.3)
    ctx.fillStyle = p.color
    ctx.fillRect(-p.w / 2, -p.h / 2, p.w, p.h)
    ctx.restore()

    next.push(p)
  }

  particles = next
  if (particles.length > 0) {
    rafId = requestAnimationFrame(tick)
  } else {
    ctx.clearRect(0, 0, width, height)
    rafId = 0
  }
}

/** 触发一次双侧礼花齐放 */
function fire() {
  if (typeof window === 'undefined') return
  if (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return
  const canvas = canvasRef.value
  if (!canvas || !canvas.getContext('2d')) return

  const w = window.innerWidth
  const h = window.innerHeight
  // 左侧与右侧底部向舞台中央斜上发射
  spawnCannon(w * 0.14, h * 0.82, -Math.PI * 0.34, 0.52, 54)
  spawnCannon(w * 0.86, h * 0.82, -Math.PI * 0.66, 0.52, 54)
  // 顶部中央轻撒补充层次
  spawnCannon(w * 0.5, h * 0.14, Math.PI * 0.5, 1.4, 24)

  if (!rafId) {
    lastTs = performance.now()
    rafId = requestAnimationFrame(tick)
  }
}

onBeforeUnmount(() => {
  if (rafId) cancelAnimationFrame(rafId)
  particles = []
})

defineExpose({ fire })
</script>

<template>
  <canvas
    ref="canvasRef"
    class="pointer-events-none fixed inset-0 z-50 h-full w-full"
    aria-hidden="true"
  />
</template>

// Web rendering of Stringers' border-beam-card.tsx. The form supplies its own surface and controls.
export const BEAM_PADDING = 26;
const SAMPLES = 360;
const TAU = Math.PI * 2;
const BEAM_LENGTH = 0.36;
const GHOST_LENGTH = 0.2;
const GHOST_PHASE = 0.59;
const GLOW_SCALE = 0.5;

export interface BorderBeamFrame {
  phase: number;
  grab: number;
  flareK: number;
  flare: number;
  boost: number;
  breathe: number;
  palette: readonly number[];
}

type Point = { x: number; y: number };

// Three cubics per corner, as in the continuous-corner path in the reference.
const CORNER = [
  [1.08849296, 0, 0.86840694, 0, 0.63149379, 0.07491139],
  [0.37282383, 0.16905956, 0.16905956, 0.37282383, 0.07491139, 0.63149379],
  [0, 0.86840694, 0, 1.08849296, 0, 1.52866498],
];

function makeOutline(width: number, height: number, radius: number) {
  const first = { x: width / 2, y: 0 };
  const path = new Path2D();
  path.moveTo(first.x, first.y);
  const vertices = [first];
  for (const [x, y, ux, uy, vx, vy] of [
    [width, 0, -1, 0, 0, 1], [width, height, 0, -1, -1, 0],
    [0, height, 1, 0, 0, -1], [0, 0, 0, 1, 1, 0],
  ]) {
    const point = (u: number, v: number) => ({
      x: x + (ux * u + vx * v) * radius, y: y + (uy * u + vy * v) * radius,
    });
    let start = point(1.528665, 0);
    path.lineTo(start.x, start.y);
    vertices.push(start);
    for (const [u1, v1, u2, v2, u3, v3] of CORNER) {
      const a = point(u1, v1);
      const b = point(u2, v2);
      const end = point(u3, v3);
      path.bezierCurveTo(a.x, a.y, b.x, b.y, end.x, end.y);
      for (let step = 1; step <= 24; step++) {
        const t = step / 24;
        const s = 1 - t;
        vertices.push({
          x: s ** 3 * start.x + 3 * s * s * t * a.x + 3 * s * t * t * b.x + t ** 3 * end.x,
          y: s ** 3 * start.y + 3 * s * s * t * a.y + 3 * s * t * t * b.y + t ** 3 * end.y,
        });
      }
      start = end;
    }
  }
  path.closePath();
  vertices.push(first);
  const lengths = [0];
  for (let i = 1; i < vertices.length; i++) {
    const prev = vertices[i - 1];
    lengths.push(lengths[i - 1] + Math.hypot(vertices[i].x - prev.x, vertices[i].y - prev.y));
  }
  let end = 1;
  const samples = Array.from({ length: SAMPLES }, (_, i) => {
    const distance = i / SAMPLES * lengths[lengths.length - 1];
    while (end < lengths.length - 1 && lengths[end] < distance) end++;
    const from = vertices[end - 1];
    const to = vertices[end];
    const t = (distance - lengths[end - 1]) / (lengths[end] - lengths[end - 1] || 1);
    return { x: from.x + (to.x - from.x) * t, y: from.y + (to.y - from.y) * t };
  });
  return { path, samples };
}

const LAYERS = [
  { width: 12, blur: 26, alpha: 0.62, power: 1.2, cap: 0, clip: 'outside' },
  { width: 5, blur: 9, alpha: 0.85, power: 1.35, cap: 0, clip: 'outside' },
  { width: 18, blur: 20, alpha: 0.48, power: 1.12, cap: 0, clip: 'inside' },
  { width: 1.6, blur: 0, alpha: 1, power: 1.9, cap: 0.8, clip: 'none' },
  { width: 2.6, blur: 2.2, alpha: 0.8, power: 2.6, cap: 1.3, clip: 'none' },
] as const;

function rgba(palette: readonly number[], index: number, alpha: number) {
  return `rgba(${Math.round(palette[index] * 255)},${Math.round(palette[index + 1] * 255)},${Math.round(palette[index + 2] * 255)},${Math.min(1, alpha)})`;
}

function beamColor(palette: readonly number[], u: number, alpha: number) {
  const band = u < .1 ? 0 : u < .27 ? 1 : u < .51 ? 2 : 3;
  const from = band * 3;
  const t = Math.min(1, (u - colorStops[band]) / (colorStops[band + 1] - colorStops[band]));
  const channel = (i: number) => Math.round((palette[from + i] * (1 - t) + palette[from + i + 3] * t) * 255);
  return `rgba(${channel(0)},${channel(1)},${channel(2)},${Math.min(1, alpha)})`;
}

const colorStops = [0, .1, .27, .51, .85];

export class BorderBeamRenderer {
  private readonly ctx: CanvasRenderingContext2D | null;
  private readonly work = document.createElement('canvas');
  private readonly paint = this.work.getContext('2d');
  private samples: Point[] = [];
  private path = new Path2D();
  private outside = new Path2D();
  private width = 0;
  private height = 0;
  private radius = 0;
  private ratio = 1;

  constructor(private readonly canvas: HTMLCanvasElement) {
    this.ctx = canvas.getContext('2d');
  }

  resize(width: number, height: number, radius: number, dpr: number) {
    const ratio = Math.min(2, Math.max(1, dpr));
    const r = Math.min(radius, width / (2 * 1.528665), height / (2 * 1.528665));
    if (this.width === width && this.height === height && this.radius === r && this.ratio === ratio) return;
    this.width = width;
    this.height = height;
    this.radius = r;
    this.ratio = ratio;
    this.canvas.width = Math.ceil((width + 2 * BEAM_PADDING) * ratio);
    this.canvas.height = Math.ceil((height + 2 * BEAM_PADDING) * ratio);
    this.work.width = Math.ceil((width + 2 * BEAM_PADDING) * GLOW_SCALE);
    this.work.height = Math.ceil((height + 2 * BEAM_PADDING) * GLOW_SCALE);
    const { path, samples } = makeOutline(width, height, r);
    this.path = path;
    this.samples = samples;
    this.outside = new Path2D(path);
    this.outside.rect(-BEAM_PADDING, -BEAM_PADDING, this.canvas.width / ratio, this.canvas.height / ratio);
    this.ctx?.setTransform(ratio, 0, 0, ratio, BEAM_PADDING * ratio, BEAM_PADDING * ratio);
    this.paint?.setTransform(GLOW_SCALE, 0, 0, GLOW_SCALE, BEAM_PADDING * GLOW_SCALE, BEAM_PADDING * GLOW_SCALE);
  }

  nearestPhase(x: number, y: number) {
    let best = 0;
    let distance = Infinity;
    for (let i = 0; i < this.samples.length; i++) {
      const p = this.samples[i];
      const d = (x - p.x) ** 2 + (y - p.y) ** 2;
      if (d < distance) {
        best = i;
        distance = d;
      }
    }
    return best / SAMPLES;
  }

  private pointAt(phase: number) {
    const n = (phase - Math.floor(phase)) * SAMPLES;
    const i = Math.floor(n);
    const t = n - i;
    const a = this.samples[i];
    const b = this.samples[(i + 1) % SAMPLES];
    return { x: a.x + (b.x - a.x) * t, y: a.y + (b.y - a.y) * t };
  }

  // Browsers without conic gradients still animate the same perimeter, colors and companion.
  private strokeSampledTrail(ctx: CanvasRenderingContext2D, frame: BorderBeamFrame, ghost: boolean) {
    const length = ghost ? GHOST_LENGTH : BEAM_LENGTH;
    const end = frame.phase + (ghost ? GHOST_PHASE : 0);
    const steps = Math.ceil(SAMPLES * length);
    let prev = this.pointAt(end);
    ctx.lineWidth = ghost ? 2.6 : 1.6;
    ctx.lineCap = 'round';
    for (let i = 1; i <= steps; i++) {
      const u = i / steps;
      const next = this.pointAt(end - length * u);
      const alpha = ghost ? Math.sin(Math.PI * u) ** 2 * (0.2 + frame.breathe * 0.1) : (1 - u) ** 1.9;
      ctx.strokeStyle = beamColor(frame.palette, ghost ? 0.25 + 0.75 * u : u, alpha * frame.boost);
      ctx.beginPath();
      ctx.moveTo(prev.x, prev.y);
      ctx.lineTo(next.x, next.y);
      ctx.stroke();
      prev = next;
    }
  }

  draw(frame: BorderBeamFrame) {
    const ctx = this.ctx;
    const paint = this.paint;
    if (!ctx || !paint || !this.samples.length || !this.width || !this.height) return;
    const { palette, phase, boost } = frame;
    const head = this.pointAt(phase);
    const cx = this.width / 2;
    const cy = this.height / 2;
    const start = Math.atan2(head.y - cy, head.x - cx);
    const angleStop = (offset: number) => {
      if (offset === 1) return 1;
      const p = this.pointAt(phase + offset);
      const angle = Math.atan2(p.y - cy, p.x - cx) - start;
      return (angle < 0 ? angle + TAU : angle) / TAU;
    };
    const pad = BEAM_PADDING;
    const w = this.canvas.width / this.ratio;
    const h = this.canvas.height / this.ratio;
    ctx.clearRect(-pad, -pad, w, h);

    const glow = (radius: number, stops: number[][]) => {
      const gradient = ctx.createRadialGradient(head.x, head.y, 0, head.x, head.y, radius);
      for (const [position, color, alpha] of stops) gradient.addColorStop(position, rgba(palette, color, alpha));
      ctx.fillStyle = gradient;
      ctx.fillRect(head.x - radius, head.y - radius, radius * 2, radius * 2);
    };
    // Retain the host's real surface and content underneath the two transparent light fields.
    ctx.save();
    ctx.clip(this.outside, 'evenodd');
    glow(230, [[0, 3, 0.115 * boost], [0.45, 12, 0.042 * boost], [1, 12, 0]]);
    ctx.restore();
    ctx.save();
    ctx.clip(this.path);
    glow(150, [[0, 3, 0.2 * boost], [0.4, 12, 0.07 * boost], [1, 12, 0]]);
    ctx.restore();
    ctx.lineWidth = 1;
    ctx.strokeStyle = rgba(palette, 3, 0.05 + 0.04 * frame.breathe + 0.5 * frame.flare);
    ctx.stroke(this.path);

    // Gradient stops follow arc length even on wide cards, not the angle of a rotating square.
    ctx.globalCompositeOperation = 'lighter';
    if (typeof paint.createConicGradient !== 'function' || typeof paint.filter !== 'string') {
      this.strokeSampledTrail(ctx, frame, false);
      this.strokeSampledTrail(ctx, frame, true);
    } else {
      const mainStops = Array.from({ length: 21 }, (_, i) => angleStop(1 - BEAM_LENGTH + BEAM_LENGTH * i / 20));
      const ghostStops = Array.from({ length: 13 }, (_, i) => angleStop(GHOST_PHASE - GHOST_LENGTH + GHOST_LENGTH * i / 12));
      for (const layer of LAYERS) {
        // Tint the narrow stroke first, then blur it. Blurring a white mask before
        // tinting would leave an angular color seam across the card at the beam head.
        const diffuse = layer.clip !== 'none';
        const target = diffuse ? paint : ctx;
        target.save();
        if (diffuse) target.clearRect(-pad, -pad, this.work.width / GLOW_SCALE, this.work.height / GLOW_SCALE);
        if (layer.blur) target.filter = `blur(${layer.blur * (diffuse ? GLOW_SCALE : this.ratio)}px)`;
        const gradient = target.createConicGradient(start, cx, cy);
        gradient.addColorStop(0, 'transparent');
        const alpha = layer.alpha * boost;
        ghostStops.forEach((stop, j) => {
          const u = 1 - j / 12;
          const gain = Math.sin(Math.PI * u) ** 2 * (0.2 + 0.1 * frame.breathe);
          gradient.addColorStop(stop, beamColor(palette, 0.25 + 0.75 * u, gain * alpha));
        });
        mainStops.forEach((stop, j) => {
          const u = 1 - j / 20;
          gradient.addColorStop(stop, beamColor(palette, layer.cap ? u : 0.25 + 0.75 * u, (1 - u) ** layer.power * alpha));
        });
        target.lineWidth = layer.width;
        target.strokeStyle = gradient;
        target.stroke(this.path);
        if (layer.cap) {
          target.fillStyle = rgba(palette, 0, alpha);
          target.beginPath();
          target.arc(head.x, head.y, layer.cap, 0, TAU);
          target.fill();
        }
        target.restore();
        if (diffuse) {
          ctx.save();
          if (layer.clip === 'inside') ctx.clip(this.path);
          else ctx.clip(this.outside, 'evenodd');
          ctx.drawImage(this.work, -pad, -pad, this.work.width / GLOW_SCALE, this.work.height / GLOW_SCALE);
          ctx.restore();
        }
      }
    }
    glow(20 + 8 * frame.grab + 14 * frame.flare, [[0, 0, 0.95], [0.16, 3, 0.38], [0.45, 3, 0.1], [1, 3, 0]]);
    if (frame.flareK > 0) {
      const eased = 1 - frame.flareK ** 3;
      const spread = eased * 26;
      ctx.save();
      const blur = 2 + 8 * eased;
      if (typeof ctx.filter === 'string') ctx.filter = `blur(${blur * this.ratio}px)`;
      else {
        ctx.shadowBlur = blur * this.ratio * 2;
        ctx.shadowColor = rgba(palette, 3, 1);
      }
      ctx.lineWidth = 2;
      ctx.strokeStyle = rgba(palette, 3, 0.7 * frame.flareK ** 1.6);
      const ring = new Path2D();
      // arcTo is available in older installed WebViews which do not yet have roundRect.
      const r = this.radius + spread;
      const l = -spread, t = -spread, right = this.width + spread, bottom = this.height + spread;
      ring.moveTo(l + r, t);
      ring.arcTo(right, t, right, bottom, r);
      ring.arcTo(right, bottom, l, bottom, r);
      ring.arcTo(l, bottom, l, t, r);
      ring.arcTo(l, t, right, t, r);
      ring.closePath();
      ctx.stroke(ring);
      ctx.restore();
    }
    ctx.globalCompositeOperation = 'source-over';
  }
}

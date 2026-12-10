// Stringers E12, Send Micro Flight. Distances are in CSS pixels; durations are milliseconds.
export const flightMs = 720;
export const checkAtMs = 70 + 250;
export const deliveryAtMs = checkAtMs + 360;
export const dockAtMs = deliveryAtMs + 2600;
export const planePath = ['M21.7 2.3 L2.6 9.5 L9.6 12.4 Z', 'M21.7 2.3 L11.6 14.4 L14.5 21.4 Z'];
export const checkPath = 'M3.2 8.6 L6.6 12 L12.9 4.3';
export const clamp = (v: number) => Math.min(1, Math.max(0, v));

// Solve the source's mass-1 damped oscillator analytically. Velocity carries through
// retargeting while dragging, independently of browser refresh rate and dropped frames.
export class PlaneSpring {
  private start: number;
  private velocity = 0;
  private target: number;
  private since = 0;
  private response = 0.4;
  private dampingFraction = 0.64;

  constructor(value: number) { this.start = this.target = value; }

  reset(value: number) {
    this.start = this.target = value;
    this.velocity = 0;
  }

  to(target: number, response: number, dampingFraction: number, now: number) {
    const state = this.sample(now);
    this.start = state.value;
    this.velocity = state.velocity;
    this.target = target;
    this.since = now;
    this.response = response;
    this.dampingFraction = dampingFraction;
  }

  sample(now: number) {
    const t = Math.max(0, (now - this.since) / 1000);
    const w = 2 * Math.PI / this.response;
    const decay = w * this.dampingFraction;
    const oscillation = w * Math.sqrt(1 - this.dampingFraction ** 2);
    const a = this.start - this.target;
    const b = (this.velocity + decay * a) / oscillation;
    const angle = oscillation * t;
    const damping = Math.exp(-decay * t);
    const distance = damping * (a * Math.cos(angle) + b * Math.sin(angle));
    const velocity = damping * oscillation * (b * Math.cos(angle) - a * Math.sin(angle)) - decay * distance;
    const settled = Math.abs(distance) <= 0.0005 && Math.abs(velocity) <= 0.005;
    return { value: settled ? this.target : this.target + distance, velocity: settled ? 0 : velocity, settled };
  }
}

// Cubic-bezier timing solves Bx(t)=elapsed first, then returns By(t).
function bezierAt(t: number, a: number, b: number) {
  return 3 * (1 - t) ** 2 * t * a + 3 * (1 - t) * t ** 2 * b + t ** 3;
}

export function flightProgress(elapsed: number) {
  const x = clamp(elapsed / flightMs);
  if (x === 0 || x === 1) return x;
  let low = 0, high = 1;
  for (let i = 0; i < 16; i++) {
    const mid = (low + high) / 2;
    if (bezierAt(mid, 0.32, 0.24) < x) low = mid;
    else high = mid;
  }
  return bezierAt((low + high) / 2, 0.04, 1);
}

export function flightPoint(t: number) {
  const a = 2 * (1 - t) * t, b = t * t;
  return {
    x: a * 40 + b * 52, y: a * -46 + b * -158,
    angle: Math.atan2(2 * (1 - t) * -46 + 2 * t * -112, 2 * (1 - t) * 40 + 2 * t * 12),
  };
}

export const trailDots = (() => {
  const points = Array.from({ length: 401 }, (_, i) => flightPoint(i / 400));
  const lengths = [0];
  for (let i = 1; i < points.length; i++) {
    const prev = points[i - 1], point = points[i];
    lengths.push(lengths[i - 1] + Math.hypot(point.x - prev.x, point.y - prev.y));
  }
  const total = lengths[lengths.length - 1];
  const dots = [];
  let i = 0;
  for (let distance = 0.75; distance < total; distance += 6.5) {
    while (lengths[i] < distance) i++;
    dots.push({ ...points[i], fraction: distance / total });
  }
  return dots;
})();

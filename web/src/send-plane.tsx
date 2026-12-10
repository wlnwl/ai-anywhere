import { createRef, useCallback, useId, useLayoutEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import {
  checkAtMs, checkPath, clamp, deliveryAtMs, dockAtMs, flightMs, flightPoint, flightProgress,
  planePath, PlaneSpring, trailDots,
} from './send-plane-motion';

type Phase = 'ready' | 'charging' | 'flying' | 'confirmed' | 'docking';
type Origin = {
  x: number; y: number; flipX: number; flipY: number; radius: number; host: Element; started: number;
  ghost?: { text: string; x: number; y: number; width: number; font: string; color: string };
};
type Attempt = { started: number; confirmed: boolean; docked: boolean; bubble: HTMLElement | null; ticksStarted?: number };
type Delivery = { node: HTMLElement; started: number };
export type SendPlaneReceipt = { confirm(): void; fail(): void; arrive(node: HTMLElement): void };
const silentReceipt: SendPlaneReceipt = { confirm() {}, fail() {}, arrive() {} };

function hasAnimationClock() {
  return typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function'
    && typeof window.cancelAnimationFrame === 'function';
}

function Glyph() {
  return <g fill="currentColor" stroke="currentColor" strokeWidth="1.1" strokeLinejoin="round">
    {planePath.map(d => <path key={d} d={d} />)}
  </g>;
}

function arrivalKeyframes(width: number, height: number) {
  const spring = new PlaneSpring(0);
  spring.to(1, 0.44, 0.7, 0);
  const frames: Keyframe[] = [];
  for (let ms = 0; ms <= 2200; ms += 1000 / 120) {
    const { value, settled } = spring.sample(ms);
    const scale = Math.max(0.01, 0.55 + 0.45 * value);
    frames.push({
      opacity: clamp(value),
      transform: `translate(${(1 - scale) * width / 2}px, ${(1 - scale) * height / 2 + (1 - value) * 26}px) scale(${scale})`,
      transformOrigin: 'center',
    });
    if (settled) break;
  }
  return frames;
}

const tickA = [[0, 4.125], [3.25, 7.5], [8.84, 0.375]];
const tickB = [[4.94, 5.55], [7.41, 7.5], [13, 0.375]];
const tickLengths = [tickA, tickB].map(([a, b, c]) =>
  Math.hypot(b[0] - a[0], b[1] - a[1]) + Math.hypot(c[0] - b[0], c[1] - b[1]));
const tickSplit = tickLengths[0] / (tickLengths[0] + tickLengths[1]);

function DeliveryTicks({ started }: { started: number }) {
  const [ref] = useState(() => createRef<SVGSVGElement>());
  useLayoutEffect(() => {
    const elapsed = Math.max(0, performance.now() - started);
    if (!ref.current || elapsed >= 340 || window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return;
    const animations = Array.from(ref.current.children).map((path, i) => {
      const hidden = String(tickLengths[i] + 2);
      const animation = path.animate?.([
        { strokeDashoffset: hidden, offset: 0 },
        { strokeDashoffset: i ? hidden : '0', offset: tickSplit },
        { strokeDashoffset: '0', offset: 1 },
      ], { duration: 340, easing: 'cubic-bezier(0,0,0.58,1)' });
      if (animation) animation.currentTime = elapsed;
      return animation;
    });
    return () => animations.forEach(a => a?.cancel());
  }, [ref, started]);
  return <svg ref={ref} className="send-plane-delivery" viewBox="0 0 15 9.5" aria-hidden="true"
    fill="none" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" strokeLinejoin="round">
    {[tickA, tickB].map((points, i) => <path key={i} strokeDasharray={`${tickLengths[i]} ${tickLengths[i] + 4}`}
      d={points.map(([x, y], index) => `${index ? 'L' : 'M'}${x + 1} ${y + 1}`).join(' ')} />)}
  </svg>;
}

// The business handler owns the send. This director only observes gestures and
// visualizes one attempt at a time; a late ACK cannot finish another attempt.
class SendPlaneDirector {
  readonly button = createRef<HTMLButtonElement>();
  readonly icon = createRef<HTMLSpanElement>();
  readonly flying = createRef<SVGGElement>();
  readonly ripple = createRef<SVGCircleElement>();
  readonly trail = createRef<SVGGElement>();
  private readonly charge = new PlaneSpring(0);
  private readonly ready = new PlaneSpring(1);
  private readonly sent = new PlaneSpring(0);
  private phase: Phase = 'ready';
  private attempt: Attempt | null = null;
  private frame = 0;
  private checkTimer = 0;
  private dockTimer = 0;
  private overlayTimer = 0;
  private deliveryTimer = 0;
  private arrival: Animation | undefined;
  private pointer: { id: number; x: number; y: number } | null = null;
  private reduce: MediaQueryList | null = null;

  constructor(private readonly setOrigin: (value: Origin | null) => void,
    private readonly setDelivered: (value: Delivery | null) => void) {}

  launch(text?: string): SendPlaneReceipt {
    const button = this.button.current;
    if (!button?.isConnected || typeof button.getBoundingClientRect !== 'function' || !hasAnimationClock()) return silentReceipt;
    const bounds = this.icon.current?.getBoundingClientRect() ?? button.getBoundingClientRect();
    if (!bounds.width || !bounds.height) return silentReceipt;
    this.clearTimers();
    const now = performance.now();
    const attempt: Attempt = this.attempt = { started: now, confirmed: false, docked: false, bubble: null };
    this.arrival?.cancel();
    this.setDelivered(null);
    this.charge.to(0, 0.3, 0.55, now);
    this.ready.reset(this.reduce?.matches ? 1 : 0);
    this.sent.reset(0);
    this.phase = 'flying';
    const x = bounds.left + bounds.width / 2;
    const y = bounds.top + bounds.height / 2;
    const dialog = button.closest('dialog[open]');
    const limits = dialog?.getBoundingClientRect();
    const left = Math.max(0, limits?.left ?? 0), right = Math.min(window.innerWidth, limits?.right ?? window.innerWidth);
    const top = Math.max(0, limits?.top ?? 0), bottom = Math.min(window.innerHeight, limits?.bottom ?? window.innerHeight);
    // Mirror only when the original +52/-158 flight would leave the viewport.
    const input = text && !this.reduce?.matches
      ? button.closest('.composer, .room-composer')?.querySelector('textarea') : null;
    const field = input?.getBoundingClientRect();
    const style = input && window.getComputedStyle(input);
    this.setOrigin(this.reduce?.matches ? null : {
      x, y, flipX: x + 52 + 17 > right && x - left > right - x ? -1 : 1,
      flipY: y - 158 - 17 < top && y - top < bottom - y ? -1 : 1,
      radius: Math.min(button.clientWidth, button.clientHeight, 36) / 2,
      host: dialog ?? document.body, started: now,
      ghost: text && field?.width && style ? {
        text: text.split('\n', 1)[0].slice(0, 180),
        x: field.left + Number.parseFloat(style.paddingLeft || '0'),
        y: field.top + Number.parseFloat(style.paddingTop || '0'),
        width: field.width - Number.parseFloat(style.paddingLeft || '0') - Number.parseFloat(style.paddingRight || '0'),
        font: style.font, color: style.color,
      } : undefined,
    });
    this.scheduleDock(dockAtMs);
    this.overlayTimer = window.setTimeout(() => this.setOrigin(null), flightMs);
    this.wake();
    return {
      arrive: node => {
        if (this.attempt !== attempt || attempt.bubble === node || !node.isConnected) return;
        // The provisional conversation's timeline remounts when the server assigns a
        // thread ID. Its replacement is the same message and only needs its receipt.
        const firstMount = attempt.bubble === null;
        attempt.bubble = node;
        if (firstMount && !this.reduce?.matches && typeof node.animate === 'function') {
          const { width, height } = node.getBoundingClientRect();
          const frames = arrivalKeyframes(width, height);
          this.arrival = node.animate(frames, {
            duration: (frames.length - 1) * 1000 / 120,
            delay: Math.max(0, attempt.started + 70 - performance.now()), fill: 'backwards',
          });
        }
        this.showDelivery(attempt);
      },
      confirm: () => {
        if (this.attempt !== attempt || attempt.confirmed) return;
        attempt.confirmed = true;
        this.showDelivery(attempt);
        const time = performance.now();
        const showAt = Math.max(attempt.started + checkAtMs, time);
        this.checkTimer = window.setTimeout(() => {
          if (this.attempt !== attempt) return;
          this.phase = 'confirmed';
          this.ready.reset(0);
          this.sent.to(1, 0.34, 0.56, performance.now());
          this.wake();
        }, this.reduce?.matches ? 0 : showAt - time);
        // Even a delayed ACK gets its own check before the resting plane returns.
        this.scheduleDock(Math.max(attempt.started + dockAtMs, showAt + 2600) - time);
      },
      fail: () => {
        if (this.attempt !== attempt || attempt.confirmed) return;
        this.clearTimers();
        this.arrival?.cancel();
        this.setDelivered(null);
        this.dock();
        this.attempt = null;
      },
    };
  }

  private showDelivery(attempt: Attempt) {
    if (!attempt.confirmed || !attempt.bubble) return;
    const node = attempt.bubble;
    window.clearTimeout(this.deliveryTimer);
    this.deliveryTimer = window.setTimeout(() => {
      if (this.attempt === attempt && attempt.bubble === node && node.isConnected) {
        attempt.ticksStarted ??= performance.now();
        this.setDelivered({ node, started: attempt.ticksStarted });
      }
    }, this.reduce?.matches ? 0 : Math.max(0, attempt.started + deliveryAtMs - performance.now()));
  }

  private scheduleDock(delay: number) {
    window.clearTimeout(this.dockTimer);
    this.dockTimer = window.setTimeout(() => this.dock(), delay);
  }

  private dock() {
    if (this.attempt) this.attempt.docked = true;
    this.setOrigin(null);
    const now = performance.now();
    this.ready.to(1, 0.4, 0.64, now);
    this.sent.to(0, 0.4, 0.64, now);
    this.charge.to(0, 0.4, 0.64, now);
    this.phase = 'docking';
    this.wake();
  }

  private wake = () => {
    if (!this.frame) this.frame = window.requestAnimationFrame(this.draw);
  };

  private draw = (now: number) => {
    this.frame = 0;
    const reduced = this.reduce?.matches;
    const charge = this.charge.sample(now);
    const ready = this.ready.sample(now);
    const sent = this.sent.sample(now);
    const settled = charge.settled && ready.settled && sent.settled;
    if (this.phase === 'docking' && (reduced || settled)) this.phase = 'ready';
    const icon = this.icon.current;
    if (icon) {
      const r = reduced ? Number(this.phase !== 'confirmed') : ready.value;
      const c = reduced ? 0 : charge.value;
      const s = reduced ? Number(this.phase === 'confirmed') : sent.value;
      icon.dataset.phase = this.phase;
      icon.style.setProperty('--send-plane-pull', String(1 - 0.06 * c));
      const rest = icon.children[0] as SVGSVGElement;
      rest.style.opacity = String(clamp(r));
      rest.style.transform = `translate(${-11 + (10 - 3.4 * c) * r}px,${11 + (-10 + 3.4 * c) * r}px) scale(${Math.max(0.01, 0.4 + (0.6 - 0.1 * c) * r)}) rotate(${-18 + (18 - 4 * c) * r}deg)`;
      const check = icon.children[1] as SVGSVGElement;
      check.style.opacity = String(clamp(s));
      check.style.transform = `scale(${Math.max(0.01, 0.2 + 0.8 * s)}) rotate(${-30 * (1 - s)}deg)`;
    }
    const elapsed = this.attempt ? now - this.attempt.started : flightMs;
    const inFlight = !reduced && !!this.attempt && !this.attempt.docked && elapsed < flightMs;
    if (inFlight) {
      const p = flightProgress(elapsed);
      const { x, y, angle } = flightPoint(p);
      const flying = this.flying.current;
      if (flying) {
        const lift = 1 + 0.2 * Math.sin(p * Math.PI) - 0.38 * p;
        flying.setAttribute('transform', `translate(${x} ${y}) scale(${lift}) rotate(${angle * 180 / Math.PI + 45}) translate(-1 1)`);
        flying.style.opacity = String(p <= 0.001 ? 0 : p < 0.6 ? 1 : Math.max(0, 1 - (p - 0.6) / 0.4));
      }
      if (this.ripple.current) {
        this.ripple.current.style.opacity = String(p <= 0.001 ? 0 : (1 - p) * 0.55);
        this.ripple.current.setAttribute('transform', `scale(${1 + 0.85 * p})`);
      }
      const trail = this.trail.current;
      if (trail) {
        trail.style.opacity = String(p <= 0.001 ? 0 : Math.min(1, (1 - p) * 2.4) * 0.75);
        for (let i = 0; i < trailDots.length; i++) {
          const f = trailDots[i].fraction;
          (trail.children[i] as SVGRectElement).style.visibility =
            f >= Math.max(0, p - 0.46) && f <= Math.max(0, p - 0.07) ? 'visible' : 'hidden';
        }
      }
    }
    if (inFlight || (!reduced && !settled)) this.wake();
  };

  private clearTimers() {
    window.clearTimeout(this.checkTimer);
    window.clearTimeout(this.dockTimer);
    window.clearTimeout(this.overlayTimer);
    window.clearTimeout(this.deliveryTimer);
  }

  connect() {
    if (!hasAnimationClock()) return;
    const cancelFrame = window.cancelAnimationFrame.bind(window);
    this.reduce = window.matchMedia?.('(prefers-reduced-motion: reduce)') ?? null;
    const onPreference = () => {
      if (this.reduce?.matches) this.setOrigin(null);
      this.wake();
    };
    let guardTimer = 0;
    let cancelledPointer: number | null = null;
    // Native clicks dispatch the sole submit. Only a timed-out/cancelled pointer gesture
    // can be suppressed; keyboard and accessibility activation have click detail zero.
    const cancelClick = (event: MouseEvent) => {
      if (event.detail === 0 || cancelledPointer === null || !this.button.current?.contains(event.target as Node)) return;
      cancelledPointer = null;
      event.preventDefault();
      event.stopImmediatePropagation();
    };
    const down = (e: PointerEvent) => {
      const button = this.button.current;
      if (!e.isPrimary || e.button !== 0 || !button || button.disabled || !this.icon.current ||
          !button.contains(e.target as Node) || this.pointer) return;
      this.pointer = { id: e.pointerId, x: e.clientX, y: e.clientY };
      cancelledPointer = null;
      if (e.isTrusted) button.setPointerCapture?.(e.pointerId);
      guardTimer = window.setTimeout(() => {
        if (this.pointer?.id !== e.pointerId) return;
        cancelledPointer = e.pointerId;
        this.pointer = null;
        this.dock();
      }, 6000);
      this.phase = 'charging';
      this.ready.to(1, 0.4, 0.64, performance.now());
      this.sent.to(0, 0.4, 0.64, performance.now());
      this.charge.to(1, 0.22, 0.7, performance.now());
      this.wake();
    };
    const move = (e: PointerEvent) => {
      if (this.pointer?.id !== e.pointerId) return;
      const distance = Math.hypot(e.clientX - this.pointer.x, e.clientY - this.pointer.y);
      this.charge.to(1 + Math.min(distance / 70, 1) * 0.9, 0.22, 0.7, performance.now());
      this.wake();
    };
    const up = (e: PointerEvent) => {
      if (this.pointer?.id !== e.pointerId) return;
      window.clearTimeout(guardTimer);
      if (e.type !== 'pointerup') cancelledPointer = e.pointerId;
      this.pointer = null;
      this.phase = 'docking';
      this.charge.to(0, 0.4, 0.64, performance.now());
      this.wake();
      // A captured pointer still generates exactly one ordinary native button click on release.
    };
    const hideFlight = () => this.setOrigin(null);
    document.addEventListener('click', cancelClick, true);
    document.addEventListener('pointerdown', down, true);
    document.addEventListener('pointermove', move, true);
    document.addEventListener('pointerup', up, true);
    document.addEventListener('pointercancel', up, true);
    document.addEventListener('lostpointercapture', up, true);
    window.addEventListener('resize', hideFlight);
    this.reduce?.addEventListener?.('change', onPreference);
    return () => {
      document.removeEventListener('click', cancelClick, true);
      window.clearTimeout(guardTimer);
      document.removeEventListener('pointerdown', down, true);
      document.removeEventListener('pointermove', move, true);
      document.removeEventListener('pointerup', up, true);
      document.removeEventListener('pointercancel', up, true);
      document.removeEventListener('lostpointercapture', up, true);
      window.removeEventListener('resize', hideFlight);
      this.reduce?.removeEventListener?.('change', onPreference);
      this.clearTimers();
      this.arrival?.cancel();
      this.setDelivered(null);
      cancelFrame(this.frame);
      this.frame = 0;
      this.attempt = this.pointer = null;
      this.phase = 'ready';
      this.ready.reset(1);
      this.sent.reset(0);
      this.charge.reset(0);
      this.draw(performance.now());
      this.setOrigin(null);
    };
  }
}

export function useSendPlane(scope?: string) {
  const glowId = useId();
  const [origin, setOrigin] = useState<Origin | null>(null);
  const [delivered, setDelivered] = useState<Delivery | null>(null);
  const [director] = useState(() => new SendPlaneDirector(setOrigin, setDelivered));
  useLayoutEffect(() => director.connect(), [director, scope]);
  const flightLayer = useRef<SVGSVGElement>(null);
  const ghostLayer = useRef<HTMLSpanElement>(null);
  useLayoutEffect(() => {
    if (!origin || origin.host === document.body || !flightLayer.current) return;
    // A filtered top-layer dialog can be the containing block for fixed children.
    // Locate its actual overlay once so a modal's desktop offset is never applied twice.
    const box = flightLayer.current.getBoundingClientRect();
    flightLayer.current.firstElementChild?.setAttribute('transform',
      `translate(${origin.x - box.left} ${origin.y - box.top}) scale(${origin.flipX} ${origin.flipY})`);
    if (origin.ghost && ghostLayer.current) {
      ghostLayer.current.style.left = (origin.ghost.x - box.left) + 'px';
      ghostLayer.current.style.top = (origin.ghost.y - box.top) + 'px';
    }
  }, [origin]);
  const launch = useCallback((text?: string) => director.launch(text), [director]);
  const icon = <span className="send-plane-icon" data-phase="ready" ref={director.icon} aria-hidden="true">
    <svg viewBox="0 0 24 24" className="send-plane-rest"><Glyph /></svg>
    <svg viewBox="0 0 16 16" className="send-plane-check"><path d={checkPath}
      fill="none" stroke="currentColor" strokeWidth="2.3" strokeLinecap="round" strokeLinejoin="round" /></svg>
  </span>;
  const overlay = <>{origin && createPortal(<><svg ref={flightLayer} className="send-plane-flight" aria-hidden="true" focusable="false">
    <g transform={`translate(${origin.x} ${origin.y}) scale(${origin.flipX} ${origin.flipY})`}>
      <circle ref={director.ripple} r={origin.radius} fill="none" stroke="#8fa9ff" strokeWidth="1.2" opacity="0" />
      <g ref={director.trail} fill="#8fa9ff" opacity="0">
        {trailDots.map(dot => <rect key={dot.fraction} x="-1.5" y="-0.75" width="3" height="1.5" rx="0.75"
          transform={`translate(${dot.x} ${dot.y}) rotate(${dot.angle * 180 / Math.PI})`} />)}
      </g>
      <g ref={director.flying} className="send-plane-aircraft" opacity="0">
        <defs><radialGradient id={glowId}>
          <stop stopColor="#2e5bff" stopOpacity="0.85" />
          <stop offset="0.45" stopColor="#2e5bff" stopOpacity="0.38" />
          <stop offset="1" stopColor="#2e5bff" stopOpacity="0" />
        </radialGradient></defs>
        <circle r="17" fill={`url(#${glowId})`} />
        <svg x="-8.5" y="-8.5" width="17" height="17" viewBox="0 0 24 24"><Glyph /></svg>
      </g>
    </g>
  </svg>{origin.ghost && <span className="send-plane-ghost" ref={ghostLayer} aria-hidden="true" key={origin.started}
    style={{ left: origin.ghost.x, top: origin.ghost.y, width: origin.ghost.width, font: origin.ghost.font, color: origin.ghost.color }}
    onAnimationEnd={event => { event.currentTarget.hidden = true; }}>{origin.ghost.text}</span>}</>, origin.host)}
    {delivered && createPortal(<DeliveryTicks started={delivered.started} />, delivered.node)}
  </>;
  return { ref: director.button, launch, icon, overlay };
}

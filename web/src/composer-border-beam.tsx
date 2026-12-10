import { useEffect, useRef, type CSSProperties } from 'react';
import { BEAM_PADDING, BorderBeamRenderer } from './border-beam-renderer';
import { BorderBeamMotion } from './border-beam-motion';

// A decorative layer inside the existing composer, behind its editable content and menus.
export function ComposerBorderBeam({ running }: { running: boolean }) {
  const layerRef = useRef<HTMLDivElement>(null);
  const canvasRef = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    const layer = layerRef.current;
    const canvas = canvasRef.current;
    const host = layer?.parentElement;
    if (!host || !layer || !canvas || !canvas.getContext('2d')) return;
    const renderer = new BorderBeamRenderer(canvas);
    const motion = new BorderBeamMotion();
    const reduce = window.matchMedia('(prefers-reduced-motion: reduce)');
    let visible = true;
    let sized = false;
    let elapsed = 0;
    let previousTime: number | null = null;
    let raf = 0;
    let pointer: { id: number; x: number; y: number; moved: boolean } | null = null;

    function animate(now: number) {
      const delta = previousTime === null ? 0 : (now - previousTime) / 1000;
      previousTime = now;
      elapsed += delta;
      renderer.draw(motion.frame(elapsed, delta, layer?.dataset.beamActivity === 'running'));
      raf = requestAnimationFrame(animate);
    }
    function updatePlayback() {
      cancelAnimationFrame(raf);
      previousTime = null;
      if (!sized || document.hidden || !visible) return;
      if (reduce.matches) {
        renderer.draw({ ...motion.frame(elapsed, 0, false), grab: 0, flareK: 0, flare: 0, boost: 1 });
      } else {
        raf = requestAnimationFrame(animate);
      }
    }
    function measure() {
      if (!host || !layer) return;
      const width = layer.clientWidth;
      const height = layer.clientHeight;
      sized = width > 0 && height > 0;
      if (sized) {
        const radius = parseFloat(getComputedStyle(host).borderTopLeftRadius);
        renderer.resize(width, height, radius, Math.min(2, window.devicePixelRatio || 1));
      }
      updatePlayback();
    }
    function down(event: PointerEvent) {
      if (reduce.matches || !event.isPrimary || event.button !== 0 || !(event.target instanceof Element)) return;
      if (event.target.closest('button, input, textarea, select, label, a, summary, [role="button"], [contenteditable="true"]')) return;
      pointer = { id: event.pointerId, x: event.clientX, y: event.clientY, moved: false };
      host?.setPointerCapture(event.pointerId);
    }
    function move(event: PointerEvent) {
      if (!pointer || pointer.id !== event.pointerId || !layer) return;
      if (Math.hypot(event.clientX - pointer.x, event.clientY - pointer.y) > 6) pointer.moved = true;
      if (pointer.moved) {
        const bounds = layer.getBoundingClientRect();
        motion.dragTarget = renderer.nearestPhase(event.clientX - bounds.left, event.clientY - bounds.top);
      }
    }
    function release(event: PointerEvent) {
      if (pointer?.id !== event.pointerId) return;
      if (!pointer.moved && event.type === 'pointerup' && !reduce.matches) motion.tap(elapsed);
      pointer = null;
      motion.dragTarget = null;
    }
    const resize = new ResizeObserver(measure);
    resize.observe(layer);
    const intersection = new IntersectionObserver(([entry]) => {
      visible = entry.isIntersecting;
      updatePlayback();
    });
    intersection.observe(host);
    measure();
    host.addEventListener('pointerdown', down);
    host.addEventListener('pointermove', move);
    host.addEventListener('pointerup', release);
    host.addEventListener('pointercancel', release);
    host.addEventListener('lostpointercapture', release);
    document.addEventListener('visibilitychange', updatePlayback);
    reduce.addEventListener('change', updatePlayback);
    window.addEventListener('resize', measure);
    return () => {
      cancelAnimationFrame(raf);
      intersection.disconnect();
      resize.disconnect();
      host.removeEventListener('pointerdown', down);
      host.removeEventListener('pointermove', move);
      host.removeEventListener('pointerup', release);
      host.removeEventListener('pointercancel', release);
      host.removeEventListener('lostpointercapture', release);
      document.removeEventListener('visibilitychange', updatePlayback);
      reduce.removeEventListener('change', updatePlayback);
      window.removeEventListener('resize', measure);
    };
  }, []);
  return <div className="composer-border-beam" ref={layerRef} aria-hidden="true" data-beam-activity={running ? 'running' : 'idle'}
    style={{ '--beam-padding': BEAM_PADDING + 'px' } as CSSProperties}>
    <canvas ref={canvasRef} data-border-beam="" />
    <span className="beam-horizontal-edges" /><span className="beam-vertical-edges" />
  </div>;
}

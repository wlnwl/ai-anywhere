import assert from 'node:assert/strict';
import test from 'node:test';
import { BorderBeamMotion } from '../web/src/border-beam-motion.js';

function near(actual: number, expected: number) {
  assert.ok(Math.abs(actual - expected) < 1e-9, `expected ${expected}, got ${actual}`);
}

test('execution completes a seamless 2.75 second lap with the reference speed modulation', () => {
  const motion = new BorderBeamMotion();
  near(motion.frame(0, 0, true).phase, .18);
  near(motion.frame(2.75 / 8, .016, true).phase, .18 + .125 + .022);
  near(motion.frame(2.75, .016, true).phase, .18);
});

test('idle takes 8.25 seconds and switching speed preserves phase across refresh rates', () => {
  const run = (frames: number) => {
    const motion = new BorderBeamMotion();
    near(motion.frame(8.25 / 8, 1/60, false).phase, .18 + .125 + .022);
    const idle = motion.frame(8.25, 1/60, false).phase;
    near(idle, .18);
    near(motion.frame(8.25, 0, true).phase, idle);
    for (let i = 1; i <= frames; i++) motion.frame(8.25 + i / frames, 1/frames, true);
    const fast = motion.frame(9.25, 0, true).phase;
    near(motion.frame(9.25, 0, false).phase, fast);
    return fast;
  };
  near(run(30), run(120));
  assert.ok(run(60) > .45);
});

test('drag takes the shorter path across the seam and releases without a jump', () => {
  const motion = new BorderBeamMotion();
  motion.dragTarget = .98;
  const drag = motion.frame(0, .5, false);
  near(drag.phase, .18 - .2 * (1 - Math.exp(-.05 * 11)));
  near(drag.grab, 1 - Math.exp(-.05 * 10));
  motion.dragTarget = null;
  const released = motion.frame(0, .01, false);
  near(released.phase, drag.phase);
  near(released.grab, drag.grab * Math.exp(-.01 * 5));
});

test('rapid taps continue from the displayed palette and finish the pulse after 0.9 seconds', () => {
  const motion = new BorderBeamMotion();
  motion.tap(0);
  const quarter = motion.frame(.15, .016, false);
  assert.equal(quarter.palette.length, 15);
  near(quarter.palette[0], .55 + (1 - .55) * .15625);
  near(quarter.flare, (1 - .15 / .9) ** 2);
  motion.tap(.15);
  assert.deepEqual(motion.frame(.15, 0, true).palette, quarter.palette);
  near(motion.frame(.75, .016, true).palette[0], .72);
  near(motion.frame(1.05, .016, true).flareK, 0);
});

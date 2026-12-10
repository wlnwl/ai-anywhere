import assert from 'node:assert/strict';
import test from 'node:test';
import { BorderBeamMotion } from '../web/src/border-beam-motion.js';

function near(actual: number, expected: number) {
  assert.ok(Math.abs(actual - expected) < 1e-9, `expected ${expected}, got ${actual}`);
}

test('the beam completes a seamless 2.75 second lap with the reference speed modulation', () => {
  const motion = new BorderBeamMotion();
  near(motion.frame(0, 0).phase, .18);
  near(motion.frame(2.75 / 8, .016).phase, .18 + .125 + .022);
  near(motion.frame(2.75, .016).phase, .18);
});

test('drag takes the shorter path across the seam and releases without a jump', () => {
  const motion = new BorderBeamMotion();
  motion.dragTarget = .98;
  const drag = motion.frame(0, .5);
  near(drag.phase, .18 - .2 * (1 - Math.exp(-.05 * 11)));
  near(drag.grab, 1 - Math.exp(-.05 * 10));
  motion.dragTarget = null;
  const released = motion.frame(0, .01);
  near(released.phase, drag.phase);
  near(released.grab, drag.grab * Math.exp(-.01 * 5));
});

test('rapid taps continue from the displayed palette and finish the pulse after 0.9 seconds', () => {
  const motion = new BorderBeamMotion();
  motion.tap(0);
  const quarter = motion.frame(.15, .016);
  near(quarter.palette[0], 1 + (.9 - 1) * .15625);
  near(quarter.flare, (1 - .15 / .9) ** 2);
  motion.tap(.15);
  assert.deepEqual(motion.frame(.15, 0).palette, quarter.palette);
  near(motion.frame(.75, .016).palette[0], .92);
  near(motion.frame(1.05, .016).flareK, 0);
});

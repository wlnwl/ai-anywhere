import assert from 'node:assert/strict';
import test from 'node:test';
import { checkAtMs, deliveryAtMs, dockAtMs, flightPoint, flightProgress, PlaneSpring, trailDots } from '../web/src/send-plane-motion.js';

test('the 720 ms flight uses the reference easing on its quadratic path', () => {
  // The midpoint of the timing Bézier has x=.335 and y=.515.
  assert.ok(Math.abs(flightProgress(720 * .335) - .515) < .00003);
  assert.equal(flightProgress(-1), 0);
  assert.equal(flightProgress(721), 1);
  const halfway = flightPoint(.5);
  assert.equal(halfway.x, 33);
  assert.equal(halfway.y, -62.5);
  assert.equal(flightPoint(1).y, -158);
  assert.deepEqual([checkAtMs, deliveryAtMs, dockAtMs], [320, 680, 3280]);
});

test('retargeting a slingshot spring preserves its position and velocity', () => {
  const spring = new PlaneSpring(0);
  spring.to(1.9, .22, .7, 0);
  const drag = spring.sample(50);
  assert.ok(drag.value > 0 && drag.velocity > 0);
  spring.to(0, .3, .55, 50);
  const release = spring.sample(50);
  assert.ok(Math.abs(drag.value - release.value) < 1e-9);
  assert.ok(Math.abs(drag.velocity - release.velocity) < 1e-9);
  assert.deepEqual(spring.sample(2000), { value: 0, velocity: 0, settled: true });
});

test('the trail is spaced along the length of the curve', () => {
  assert.ok(trailDots.length > 20);
  trailDots.slice(1).forEach((dot, i) => {
    const previous = trailDots[i];
    assert.ok(dot.fraction > previous.fraction && dot.fraction < 1);
    assert.ok(Math.abs(Math.hypot(dot.x - previous.x, dot.y - previous.y) - 6.5) < .65);
  });
});

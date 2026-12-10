// Motion and palettes from https://stringers.io/motion/code/expo/border-beam-card.tsx
const PERIOD = 2.75;
const TAU = 2 * Math.PI;
// Five simultaneous colors along the comet, from its bright head to its tail.
const palettes = [
  [.55, 1, 1, .23, .62, 1, .72, .32, 1, 1, .28, .58, 1, .76, .22],
  [1, .9, .45, 1, .53, .21, 1, .27, .55, .67, .32, 1, .23, .76, 1],
  [.72, 1, .48, .18, .91, .58, .14, .8, 1, .46, .42, 1, .99, .36, .78],
];

export class BorderBeamMotion {
  dragTarget: number | null = null;
  private lastSeconds = 0;
  private travelSeconds = 0;
  private speed?: number;
  private offset = .18;
  private shown = .18;
  private grab = 0;
  private paletteIndex = 0;
  private previousPalette = palettes[0];
  private switchedAt = -10;
  private flaredAt = -10;

  private paletteAt(seconds: number) {
    const t = Math.min(1, Math.max(0, (seconds - this.switchedAt) / .6));
    const target = palettes[this.paletteIndex];
    if (t === 1) return target;
    const eased = t * t * (3 - 2 * t);
    return target.map((value, i) => this.previousPalette[i] + (value - this.previousPalette[i]) * eased);
  }

  tap(seconds: number) {
    this.previousPalette = this.paletteAt(seconds);
    this.paletteIndex = (this.paletteIndex + 1) % palettes.length;
    this.switchedAt = this.flaredAt = seconds;
  }

  frame(seconds: number, delta: number, running: boolean) {
    const dt = Math.min(.05, Math.max(0, delta));
    // Integrate the changing speed without jumping phase. Gesture and flare clocks stay in real seconds.
    const elapsed = Math.max(0, seconds - this.lastSeconds);
    const targetSpeed = running ? 1 : 1 / 3;
    const difference = (this.speed ?? targetSpeed) - targetSpeed;
    const decay = Math.exp(-5 * elapsed);
    this.travelSeconds += targetSpeed * elapsed + difference * (1 - decay) / 5;
    this.speed = targetSpeed + difference * decay;
    this.lastSeconds = seconds;
    const turns = this.travelSeconds / PERIOD;
    const auto = turns + .022 * Math.sin(TAU * turns * 2);
    if (this.dragTarget !== null) {
      let distance = this.dragTarget - (this.shown - Math.floor(this.shown));
      distance -= Math.floor(distance + .5);
      this.shown += distance * (1 - Math.exp(-dt * 11));
      this.offset = this.shown - auto;
      this.grab += (1 - this.grab) * (1 - Math.exp(-dt * 10));
    } else {
      this.shown = auto + this.offset;
      this.grab *= Math.exp(-dt * 5);
    }
    const flareK = Math.max(0, 1 - (seconds - this.flaredAt) / .9);
    const flare = flareK * flareK;
    return {
      phase: this.shown - Math.floor(this.shown), grab: this.grab, flareK, flare,
      boost: 1 + .35 * this.grab + .9 * flare,
      breathe: .5 + .5 * Math.sin(TAU * turns + 1), palette: this.paletteAt(seconds),
    };
  }
}

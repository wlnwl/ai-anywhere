// Motion and palettes from https://stringers.io/motion/code/expo/border-beam-card.tsx
const PERIOD = 2.75;
const TAU = 2 * Math.PI;
const palettes = [
  [1, .93, .8, 1, .4, .14, .86, .1, .08],
  [.9, .97, 1, .3, .58, 1, .62, .18, 1],
  [.92, 1, .9, .16, .92, .58, 0, .46, .72],
];

export class BorderBeamMotion {
  dragTarget: number | null = null;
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

  frame(seconds: number, delta: number) {
    const dt = Math.min(.05, Math.max(0, delta));
    const turns = seconds / PERIOD;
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

export type ThemeColors = {
  background: string;
  sidebar: string;
  panel: string;
  border: string;
  text: string;
  muted: string;
  accent: string;
  secondaryAccent: string;
};

export type ImportedTheme = {
  name: string;
  appearance: 'day' | 'night';
  colors: ThemeColors;
};

const colorKeys = ['background', 'sidebar', 'panel', 'border', 'text', 'muted', 'accent', 'secondaryAccent'] as const;
const codexPrefix = 'codex-theme-v1:';
export const MAX_THEME_IMPORT_LENGTH = 128 * 1024;

export const THEME_FALLBACK_COLORS: Readonly<Record<ImportedTheme['appearance'], Readonly<ThemeColors>>> = {
  day: {
    background: '#F5F7FB', sidebar: '#EAF0F8', panel: '#FFFFFF', border: '#D0DBEB',
    text: '#172639', muted: '#4D5D72', accent: '#2758A3', secondaryAccent: '#69409B',
  },
  night: {
    background: '#131A26', sidebar: '#171F2D', panel: '#202B3B', border: '#354255',
    text: '#ECF2FC', muted: '#AAB8CB', accent: '#8AB4FF', secondaryAccent: '#D1A5FA',
  },
};

function record(value: unknown): Record<string, unknown> | undefined {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    ? value as Record<string, unknown>
    : undefined;
}

function hex(value: unknown): string | undefined {
  if (typeof value !== 'string' || !/^#(?:[0-9a-f]{3}|[0-9a-f]{6})$/i.test(value)) return;
  return (value.length === 4 ? '#' + [...value.slice(1)].map(channel => channel.repeat(2)).join('') : value).toUpperCase();
}

function mode(value: unknown): ImportedTheme['appearance'] | undefined {
  if (value === 'day' || value === 'light') return 'day';
  if (value === 'night' || value === 'dark') return 'night';
}

function channels(color: string): number[] {
  return [1, 3, 5].map(index => Number.parseInt(color.slice(index, index + 2), 16));
}

export function mixThemeColors(from: string, to: string, weight: number): string {
  const target = channels(to);
  return '#' + channels(from)
    .map((value, index) => Math.round(value + (target[index] - value) * weight).toString(16).padStart(2, '0'))
    .join('').toUpperCase();
}

export function themeLuminance(color: string): number {
  const [r, g, b] = channels(color).map(value => value / 255)
    .map(value => value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4);
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

export function themeContrast(first: number, second: number): number {
  return (Math.max(first, second) + 0.05) / (Math.min(first, second) + 0.05);
}

export function readableThemeColor(color: string, fallback: string, contrastAgainst: (value: number) => number): string {
  if (contrastAgainst(themeLuminance(color)) >= 4.5) return color;
  for (let step = 1; step < 10; step += 1) {
    const adjusted = mixThemeColors(color, fallback, step / 10);
    if (contrastAgainst(themeLuminance(adjusted)) >= 4.5) return adjusted;
  }
  return fallback;
}

function completeTheme(
  label: unknown,
  appearance: ImportedTheme['appearance'],
  input: { background: string } & Partial<ThemeColors>,
): ImportedTheme {
  const name = typeof label === 'string'
    ? label.replace(/[\u0000-\u001f\u007f-\u009f\u202a-\u202e\u2066-\u2069]/g, ' ').trim().slice(0, 80)
    : '';
  const fallback = THEME_FALLBACK_COLORS[appearance];
  const { background } = input;
  const ink = input.text ?? fallback.text;
  const neutral = themeLuminance(background) >= 0.179 ? '#000000' : '#FFFFFF';
  const neutralLuminance = themeLuminance(neutral);
  // Shift a clashing surface toward the background so all surfaces support the same foreground.
  const surfaceContrast = (value: number) => themeContrast(value, neutralLuminance);
  const panel = readableThemeColor(input.panel ?? mixThemeColors(background, ink, 0.075), background, surfaceContrast);
  const sidebar = readableThemeColor(input.sidebar ?? mixThemeColors(background, panel, 0.45), background, surfaceContrast);
  const surfaces = [background, sidebar, panel].map(themeLuminance);
  const minimum = (value: number) => Math.min(...surfaces.map(surface => themeContrast(surface, value)));
  const readable = (color: string) => readableThemeColor(color, neutral, minimum);
  const text = readable(ink);
  return {
    name: name || 'Codex Theme',
    appearance,
    colors: {
      background,
      sidebar,
      panel,
      border: input.border ?? mixThemeColors(panel, text, 0.19),
      text,
      muted: readable(input.muted ?? mixThemeColors(text, panel, 0.25)),
      accent: readable(input.accent ?? fallback.accent),
      secondaryAccent: readable(input.secondaryAccent ?? fallback.secondaryAccent),
    },
  };
}

export function parseThemeImport(source: string): ImportedTheme | null {
  if (source.length > MAX_THEME_IMPORT_LENGTH) return null;
  let payload = source.trim();
  const codex = payload.startsWith(codexPrefix);
  let parsed: unknown;
  try {
    if (codex) {
      payload = payload.slice(codexPrefix.length).trimStart();
      if (!payload.startsWith('{')) {
        if (!/^[a-z\d+/_-]+={0,2}$/i.test(payload)) return null;
        const decoded = atob(payload.replace(/-/g, '+').replace(/_/g, '/'));
        payload = new TextDecoder('utf-8', { fatal: true }).decode(Uint8Array.from(decoded, byte => byte.charCodeAt(0)));
      }
    }
    // Some VS Code themes include trailing commas. Leave quoted content for JSON.parse.
    const tokens = /"(?:[^"\\]|\\(?:[\s\S]|$))*(?:"|$)|,(?=\s*[}\]])/g;
    parsed = JSON.parse(payload.replace(tokens, token => token === ',' ? '' : token));
  } catch {
    return null;
  }
  const input = record(parsed);
  if (!input) return null;
  const theme = record(input.theme);
  if (codex || theme) {
    if (!theme) return null;
    const appearance = mode(input.variant ?? input.mode);
    const background = hex(codex ? theme.surface : theme.background ?? theme.surface);
    const text = hex(theme.ink ?? theme.foreground);
    const accent = hex(theme.accent);
    if (!appearance || !background || !text || !accent) return null;
    return completeTheme(input.name, appearance, {
      background, text, accent,
      panel: codex ? undefined : hex(theme.surface),
      secondaryAccent: hex(record(theme.semanticColors)?.skill),
    });
  }

  if (Array.isArray(input.colors) || input.appearance === 'day' || input.appearance === 'night') {
    const array = Array.isArray(input.colors) ? input.colors : undefined;
    const object = record(input.colors);
    const appearance = mode(array ? input.mode : input.appearance);
    if (!appearance || (array && array.length !== colorKeys.length)) return null;
    const values = colorKeys.map((key, index) => hex(array ? array[index] : object?.[key]));
    if (values.some(value => value === undefined)) return null;
    const colors = Object.fromEntries(colorKeys.map((key, index) => [key, values[index]])) as ThemeColors;
    return completeTheme(array ? input.label : input.name, appearance, colors);
  }

  const colors = record(input.colors);
  const background = hex(colors?.['editor.background']);
  if (!colors || !background) return null;
  const appearance = mode(input.type)
    ?? (input.type === 'hcLight' ? 'day' : input.type === 'hc' ? 'night' : undefined)
    ?? (themeLuminance(background) >= 0.179 ? 'day' : 'night');
  return completeTheme(input.name, appearance, {
    background,
    sidebar: hex(colors['sideBar.background'] ?? colors['activityBar.background']),
    panel: hex(colors['panel.background'] ?? colors['editorWidget.background']),
    border: hex(colors['sideBar.border'] ?? colors['panel.border']),
    text: hex(colors['editor.foreground'] ?? colors.foreground),
    muted: hex(colors.descriptionForeground ?? colors['editorLineNumber.foreground']),
    accent: hex(colors['textLink.foreground'] ?? colors.focusBorder ?? colors['button.background']),
    secondaryAccent: hex(colors['terminal.ansiMagenta']),
  });
}

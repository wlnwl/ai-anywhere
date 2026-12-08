import { readFileSync, writeFileSync } from 'node:fs';
import { GITHUB_THEME_PALETTES } from '../web/src/github-theme-palettes.js';

const assets = new URL('../mobile-android/assets/', import.meta.url);
const themes = GITHUB_THEME_PALETTES.map(({ id, appearance, labelZh, source, colors }) => ({
  id, appearance, name: labelZh, source, colors,
}));
writeFileSync(new URL('github-themes.json', assets), JSON.stringify(themes, null, 2) + '\n');
const license = readFileSync(new URL('../web/public/licenses/github-themes.txt', import.meta.url), 'utf8');
writeFileSync(new URL('github-themes-license.txt', assets), license.replace(/\r\n/g, '\n'));

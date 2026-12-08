import QRCode from 'qrcode';
import { initializeAppearance } from './appearance';
import { dateLocale, t } from './i18n';

initializeAppearance();
document.title = t('下载 Android 客户端 · AI Anywhere', 'Download the Android app · AI Anywhere');
if (dateLocale === 'en-US') {
  for (const element of document.querySelectorAll<HTMLElement>('[data-en]')) {
    element.textContent = element.dataset.en!;
  }
}

const figure = document.querySelector<HTMLElement>('#phone-code')!;
const canvas = figure.querySelector('canvas')!;
// Share only the public page, even when the current URL contains a query or fragment.
void QRCode.toCanvas(canvas, new URL('/download.html', location.origin).href, {
  width: 192, margin: 4, color: { dark: '#101318', light: '#ffffff' },
}).then(() => { figure.hidden = false; }).catch(() => { /* The APK link works without a QR code. */ });

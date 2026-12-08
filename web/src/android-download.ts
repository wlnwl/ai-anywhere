import { initializeAppearance } from './appearance';
import { dateLocale, t } from './i18n';

initializeAppearance();
document.title = t('下载 Android 客户端 · AI Anywhere', 'Download the Android app · AI Anywhere');
if (dateLocale === 'en-US') {
  for (const element of document.querySelectorAll<HTMLElement>('[data-en]')) {
    element.textContent = element.dataset.en!;
  }
}

const narrowScreen = matchMedia('(max-width: 640px)');

async function showDesktopCode() {
  if (narrowScreen.matches) return;
  narrowScreen.removeEventListener('change', updateCode);
  const figure = document.querySelector<HTMLElement>('#phone-code')!;
  const { default: QRCode } = await import('qrcode');
  // The shared link must never include a session query or pairing fragment.
  await QRCode.toCanvas(figure.querySelector('canvas')!, new URL('/download.html', location.origin).href, {
    width: 192, margin: 4, color: { dark: '#101318', light: '#ffffff' },
  });
  figure.hidden = false;
}

function updateCode() {
  void showDesktopCode().catch(() => { /* The APK link works without a QR code. */ });
}

narrowScreen.addEventListener('change', updateCode);
updateCode();

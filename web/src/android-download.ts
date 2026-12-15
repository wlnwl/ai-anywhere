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

// Keep GitHub usable even when this deployment has no local copy or is offline.
async function showRelayDownload() {
  const response = await fetch('/downloads/android/latest.json', {
    cache: 'no-store', credentials: 'omit', redirect: 'error',
  });
  if (!response.ok || !response.headers.get('content-type')?.startsWith('application/json')) return;
  const release = await response.json();
  const tag = release?.tag_name;
  const apk = release?.assets?.[0];
  if (release?.draft !== false || release?.prerelease !== false || typeof tag !== 'string' ||
      !/^android-v\d+\.\d+\.\d+$/.test(tag) || apk?.name !== 'AIAnywhere.apk' ||
      !Number.isSafeInteger(apk.size) || apk.size <= 0 || apk.size > 256 * 1024 * 1024 ||
      typeof apk.digest !== 'string' || !/^sha256:[a-f0-9]{64}$/.test(apk.digest)) return;

  const button = document.querySelector<HTMLAnchorElement>('.download-button')!;
  button.href = '/downloads/android/' + tag + '/AIAnywhere.apk';
  button.querySelector('span')!.textContent = t('本站下载 APK', 'Download from relay');
  document.getElementById('github-backup')!.hidden = false;
  const label = document.getElementById('version-info')!;
  label.textContent = 'v' + tag.slice(9) + ' · ' + (apk.size / 1048576).toFixed(1) +
    t(' MiB · 支持断点续传', ' MiB · Resumable');
  label.hidden = false;
  const details = document.getElementById('release-checksum')!;
  details.querySelector('code')!.textContent = apk.digest.slice(7);
  details.hidden = false;
}

void showRelayDownload().catch(() => { /* The original link remains available. */ });
narrowScreen.addEventListener('change', updateCode);
updateCode();

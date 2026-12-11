import { t } from './i18n';

export function AndroidDownloadLink() {
  return <a className="android-download-link" aria-label={t('下载 Android 版', 'Download for Android')} href="/download.html" target="_blank" rel="noopener noreferrer">
    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.65"
      strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M12 3v12m-4-4 4 4 4-4M5 16v4h14v-4" />
    </svg>
    {t('下载 Android 版', 'Download for Android')}
  </a>;
}

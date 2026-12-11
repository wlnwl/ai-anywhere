import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import App, { loadCollaborationBoard } from './App';
import { hasApprovedBrowserDevice } from './device-identity';
import { sidePanelTarget } from '../../src/shared/sidepanel';
import { t } from './i18n';
import { takePairingInput } from './pairing-input';
import { initializeAppearance } from './appearance';
import { installViewportMetrics } from './viewport';
import './appearance-toggle.css';
import './styles.scss';
import './direct-chat-layout.css';
import './composer-border-beam.css';
import './send-plane.css';
import './session-sidebar.css';
import './android-download-link.css';
import './chat-outline.css';
import './room-message-menu.css';
import './reply-colors.css';
import './theme/obsidian-mist.scss';
import './theme/floating-surfaces.scss';

const researchPanel = window !== window.parent && new URLSearchParams(location.search).get('view') === 'research'
  ? sidePanelTarget(location) : null;
const workspacePage = !!researchPanel || /^\/workspace\/?$/.test(location.pathname);
initializeAppearance(workspacePage);
installViewportMetrics();
void removeObsoleteWorkers().catch(() => undefined);

let pairingStorage: Storage | undefined;
try { pairingStorage = sessionStorage; } catch { /* blocked store */ }
const initialPairingInput = takePairingInput(location, history, pairingStorage);
const initialBoard = workspacePage && !researchPanel && initialPairingInput === null && hasApprovedBrowserDevice()
  ? loadCollaborationBoard().catch(() => null) : undefined;

if (workspacePage) document.title = 'AI Anywhere · ' + t('协作工作台', 'Team workspace');
createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App initialPairingInput={initialPairingInput} workspacePage={workspacePage} initialBoard={initialBoard} researchPanel={researchPanel} />
  </StrictMode>,
);

async function removeObsoleteWorkers() {
  try { localStorage.removeItem('codex-anywhere.notifications.enabled'); } catch { /* blocked storage */ }
  if (!('serviceWorker' in navigator)) return;
  const registrations = await navigator.serviceWorker.getRegistrations();
  await Promise.all(registrations.filter(registration =>
    ![registration.installing, registration.waiting, registration.active].some(worker =>
      worker && new URL(worker.scriptURL).pathname === '/ai-task-push.js')
  ).map(registration => registration.unregister()));
}

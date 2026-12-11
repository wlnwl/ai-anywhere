// A separate notification scope, with no fetch handler or offline cache.
self.addEventListener('push', event => {
  event.waitUntil(self.registration.showNotification('AI Anywhere', {
    body: '项目任务有新进展，打开任务指挥中心查看。',
    tag: 'aia-projects', renotify: true
  }));
});
self.addEventListener('notificationclick', event => {
  event.notification.close();
  const url = new URL('/workspace?center=tasks', self.location.origin);
  event.waitUntil(self.clients.openWindow(url.href));
});

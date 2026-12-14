// Refreshes the dynamic part of the status page without reloading it.
// Served from the same origin so the Content-Security-Policy can forbid inline and third-party scripts.
(() => {
  const REFRESH_MS = 30_000;

  async function refresh() {
    if (document.hidden) return; // don't poll from background tabs
    try {
      const response = await fetch('/status/fragment', { headers: { Accept: 'text/html' } });
      if (!response.ok) return;
      const current = document.getElementById('status-content');
      const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
      const next = doc.getElementById('status-content');
      if (current && next) current.replaceWith(next);
    } catch {
      // Network hiccup: keep showing the last known state and try again next time.
    }
  }

  setInterval(refresh, REFRESH_MS);
  document.addEventListener('visibilitychange', () => { if (!document.hidden) refresh(); });
})();

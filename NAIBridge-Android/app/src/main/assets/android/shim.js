/* Android bridge for the shared Windows gallery UI (ui/app.js uses window.chrome.webview). */
(() => {
  const native = window.NAIBridgeNative;
  const listeners = [];
  native.addEventListener('message', event => {
    let data;
    try { data = JSON.parse(event.data); } catch (_) { return; }
    for (const listener of listeners) listener({ data });
  });
  window.chrome = window.chrome || {};
  window.chrome.webview = {
    postMessage: message => native.postMessage(JSON.stringify(message)),
    addEventListener: (type, listener) => { if (type === 'message') listeners.push(listener); }
  };
  const nativeCommand = cmd => native.postMessage(JSON.stringify({ cmd }));
  document.addEventListener('DOMContentLoaded', () => {
    const settings = document.getElementById('settings');
    if (settings) settings.onclick = () => nativeCommand('__settings');
    const header = document.querySelector('header');
    if (header) {
      const menu = document.createElement('button');
      menu.textContent = '⋮';
      menu.title = 'Menu';
      menu.onclick = () => nativeCommand('__menu');
      header.appendChild(menu);
    }
    const style = document.createElement('style');
    style.textContent = 'main{grid-template-columns:repeat(auto-fill,minmax(150px,1fr))}article img{height:230px}header{gap:6px;padding:8px}button,select{padding:9px 11px;font-size:15px}article footer{flex-wrap:wrap}';
    document.head.appendChild(style);
  });
})();

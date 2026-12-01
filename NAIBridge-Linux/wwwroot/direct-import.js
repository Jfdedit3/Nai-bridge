/* Called only after an explicit tap on Importer. Never clicks a generation button. */
window.naiBridgeImport = function (url, token) {
  if (window.naiBridgeCancelImport) window.naiBridgeCancelImport();
  let cancelled = false, timer, observer, sent = false, clicked = false;
  let button = null;
  const started = Date.now();
  const visible = el => el && el.getClientRects().length > 0;
  const clearOldPrompts = () => {
    // Use editor events so React/ProseMirror state is cleared, not just the DOM.
    const editors = Array.from(document.querySelectorAll('textarea,[contenteditable="true"]'))
      .filter(el => !el.closest('[role="dialog"],[aria-modal="true"]')
        && !el.disabled && !el.readOnly);
    for (const el of editors) {
      try {
      if (el.tagName === 'TEXTAREA') {
        const setter = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set;
        setter.call(el, '');
        el.dispatchEvent(new Event('input', { bubbles: true }));
        el.dispatchEvent(new Event('change', { bubbles: true }));
      } else {
        if (!el.textContent.trim()) continue;
        el.focus();
        const selection = window.getSelection();
        const range = document.createRange();
        range.selectNodeContents(el);
        selection.removeAllRanges();
        selection.addRange(range);
        // Hidden editors and some WebView versions do not support execCommand.
        // Never prevent metadata replacement because of that optional cleanup.
        document.execCommand('delete', false, null);
        el.blur();
      }
      } catch (_) { /* Metadata import must still run on unsupported editors. */ }
    }
  };
  const text = el => (el.textContent || '').trim().replace(/\s+/g, ' ').toLowerCase();
  const importButton = () => Array.from(document.querySelectorAll('button,[role="button"]'))
    .find(el => {
      const labels = [text(el), el.getAttribute('aria-label'), el.getAttribute('title')]
        .filter(Boolean).map(label => label.trim().replace(/\s+/g, ' ').toLowerCase());
      return visible(el) && labels.some(label =>
        /^(import (?:metadata|settings|prompts?|image settings)|importer (?:les )?(?:métadonnées|paramètres|réglages|prompts?))(?:\s*[.!…])?$/.test(label)
        || (/^(import|importer)$/.test(label)
          && el.closest('[role="dialog"],[aria-modal="true"]')
          && /metadata|métadonnées|image settings|paramètres|prompts/i.test(
            el.closest('[role="dialog"],[aria-modal="true"]').textContent || '')));
    });
  const fileInput = () => {
    const inputs = Array.from(document.querySelectorAll('input[type="file"]'));
    return inputs.find(el => /image|\.png/i.test(el.accept || ''))
      || inputs.find(el => !(el.accept || '').trim());
  };
  const uploadButton = () => Array.from(document.querySelectorAll('button,[role="button"]'))
    .find(el => {
      const labels = [el.getAttribute('aria-label'), el.getAttribute('title'), el.textContent].filter(Boolean);
      return visible(el) && !el.disabled && labels.some(label =>
        /^(upload image|import image|upload|importer une image|charger une image)$/i.test(label.trim()));
    });
  const cleanup = () => {
    cancelled = true;
    clearInterval(timer);
    if (observer) observer.disconnect();
    window.naiBridgeCancelImport = null;
  };
  window.naiBridgeCancelImport = cleanup;
  const finish = (ok, message) => {
    if (cancelled) return;
    cleanup();
    const notice = document.createElement('div');
    notice.textContent = message;
    Object.assign(notice.style, {
      position: 'fixed', top: '12px', right: '12px', zIndex: '2147483647',
      background: ok ? '#205238' : '#702a2a', color: 'white',
      padding: '14px', borderRadius: '8px', maxWidth: '420px'
    });
    document.body.appendChild(notice);
    setTimeout(() => notice.remove(), 12000);
  };
  let file;
  const putInInput = input => {
    const data = new DataTransfer();
    data.items.add(file);
    input.value = '';
    input.files = data.files;
    input.dispatchEvent(new Event('change', { bubbles: true }));
  };
  const tick = () => {
    if (cancelled) return;
    if (Date.now() - started > 45000) {
      finish(false, 'Import automatique non confirmé. Vérifiez votre connexion NovelAI et réessayez.');
      return;
    }
    if (!file) return;
    if (!sent) {
      // Wait for the actual editor, not a login screen or a partially hydrated page.
      const bodyText = document.body.innerText || '';
      if (!/character prompts|undesired content|generate \d|générer|personnages/i.test(bodyText)) return;
      // Do not accidentally confirm an unrelated import modal left open by the user.
      if (importButton()) {
        finish(false, 'Fermez la fenêtre d’import déjà ouverte dans NovelAI, puis réessayez.');
        return;
      }
      // Use the upload input's real change handler, never the drag-and-drop overlay.
      const input = fileInput();
      if (input) {
        sent = true;
        putInInput(input);
        return;
      }
      // Windows does not have Android's file chooser interception.
      // Wait for NovelAI's input instead of opening an unrelated native picker.
      return;
    }
    const next = importButton();
    if (!clicked && next && !next.disabled && next.getAttribute('aria-disabled') !== 'true') {
      // Leave warnings visible and refuse to import a non-reproducible image.
      if (/cannot be reproduced|generated using inpainting|generated using image2image/i.test(document.body.innerText || '')) {
        finish(false, 'Image modifiée refusée : NovelAI indique qu’elle n’est pas reproductible.');
        return;
      }
      try { clearOldPrompts(); } catch (_) { /* NovelAI can hide its editors behind the modal. */ }
      // Let controlled editor updates settle before applying the new metadata.
      clicked = true;
      button = next;
      Promise.resolve().then(() => { if (!cancelled) next.click(); })
        .catch(() => finish(false, 'Le bouton de confirmation NovelAI ne répond pas.'));
      return;
    }
    if (clicked && button && (!button.isConnected || !visible(button))) {
      finish(true, 'Prompts et réglages importés dans NovelAI.');
      return;
    }
  };
  observer = new MutationObserver(() => { try { tick(); } catch (_) { finish(false, 'Import automatique incompatible avec cette page NovelAI.'); } });
  observer.observe(document.documentElement, { childList: true, subtree: true });
  timer = setInterval(() => { try { tick(); } catch (_) { finish(false, 'Import automatique incompatible avec cette page NovelAI.'); } }, 300);
  // Decode inline PNG without fetch: NovelAI's connect-src CSP may reject data URLs.
  const png = /^data:image\/png;base64,([A-Za-z0-9+/=]+)$/.exec(url);
  const source = png
    ? Promise.resolve(new Response(new Blob([
        Uint8Array.from(atob(png[1]), c => c.charCodeAt(0))
      ], { type: 'image/png' })))
    : Promise.reject(new Error('PNG inline requis'));
  source
    .then(response => { if (!response.ok) throw new Error(); return response.blob(); })
    .then(blob => {
      if (cancelled) return;
      file = new File([blob], 'NAI-Bridge-import.png', { type: 'image/png' });
      tick();
    })
    .catch(() => finish(false, 'Impossible de transmettre le PNG à NovelAI.'));
};

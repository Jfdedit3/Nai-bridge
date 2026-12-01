(() => {
  if (window.__naiBridgeAssistantInstalled) {
    try { window.__naiBridgeMountAssistant && window.__naiBridgeMountAssistant(); } catch (_) {}
    return;
  }
  window.__naiBridgeAssistantInstalled = true;

  const CSS = `
  #nai-bridge-root{all:initial;position:fixed;top:0;right:0;height:100vh;z-index:2147483000;font-family:Segoe UI,sans-serif;color:#fafafa;box-sizing:border-box}
  #nai-bridge-root *{box-sizing:border-box;font-family:inherit}
  #nai-bridge-toggle,#nai-bridge-gallery{position:fixed;top:10px;z-index:2147483001;background:#201e24;color:#ff713e;border:1px solid #ff713e;border-radius:8px;padding:6px 10px;cursor:pointer;font-weight:700}
  #nai-bridge-toggle{right:12px}
  #nai-bridge-gallery{left:12px}
  #nai-bridge-panel{width:360px;height:100%;background:#17151a;border-left:1px solid #3d3944;display:flex;flex-direction:column;padding:10px;gap:8px}
  #nai-bridge-panel[hidden]{display:none}
  #nai-bridge-panel h1{font-size:14px;margin:0;color:#ff713e}
  #nai-bridge-panel select,#nai-bridge-panel button,#nai-bridge-panel textarea,#nai-bridge-panel input{background:#2c2931;border:1px solid #3d3944;color:#fafafa;border-radius:6px;padding:6px;width:100%}
  #nai-bridge-panel button{cursor:pointer}
  #nai-bridge-panel button:hover{border-color:#ff713e}
  #nai-bridge-panel button:disabled{opacity:.5;cursor:not-allowed}
  #nai-bridge-toolbar{display:flex;flex-wrap:wrap;gap:6px}
  #nai-bridge-toolbar button{width:auto;flex:1 1 auto}
  #nai-bridge-chat{flex:1;overflow:auto;background:#201e24;border-radius:8px;padding:8px;font-size:13px;white-space:pre-wrap}
  .nai-who{font-weight:700;margin-top:8px}
  .nai-who.you{color:#9dc9ff}
  .nai-who.bot{color:#9cd3b7}
  .nai-who.page{color:#ffb38a}
  #nai-bridge-status,#nai-bridge-page,#nai-bridge-sources{font-size:11px;color:#aaa;white-space:pre-wrap}
  #nai-bridge-proposal{background:#241c22;border:1px solid #ff713e;border-radius:8px;padding:8px;display:none}
  #nai-bridge-proposal textarea{min-height:90px}
  #nai-bridge-settings{display:none;background:#201e24;border-radius:8px;padding:8px}
  `;

  let requestId = 0, hooked = false, busy = false, connected = false, started = false;
  const pending = new Map();
  let models = [], preferred = null, proposal = null, lastSnapshot = null;

  function send(obj) {
    const payload = JSON.stringify(obj);
    if (window.external && window.external.sendMessage) window.external.sendMessage(payload);
    else throw new Error("Pont NAI Bridge indisponible.");
  }
  function invoke(cmd, args) {
    return new Promise((resolve, reject) => {
      const request = ++requestId;
      pending.set(request, { resolve, reject });
      try { send({ request, cmd, args: args || {} }); }
      catch (e) { pending.delete(request); reject(e); }
    });
  }
  function onHostMessage(raw) {
    let data = raw;
    try { data = typeof raw === "string" ? JSON.parse(raw) : raw; } catch { return; }
    if (data && data.pullProgress) {
      setStatus(data.text || "");
      const bar = document.getElementById("nai-bridge-progress");
      if (bar && data.pct >= 0) bar.value = data.pct;
      return;
    }
    if (data && data.sources) {
      const el = document.getElementById("nai-bridge-sources");
      if (el) el.textContent = data.sources;
      return;
    }
    const waiter = pending.get(data && data.request);
    if (!waiter) return;
    pending.delete(data.request);
    if (data.error) waiter.reject(data.error);
    else waiter.resolve(data.result);
  }
  function hookReceive() {
    if (hooked || !window.external || !window.external.receiveMessage) return;
    hooked = true;
    window.external.receiveMessage(onHostMessage);
  }

  function visible(e) { return e.isConnected && e.getClientRects().length > 0 && getComputedStyle(e).visibility !== "hidden"; }
  function readEditor(e) { return e.tagName === "TEXTAREA" ? e.value : e.innerText; }
  function snapshot() {
    const href = location.href;
    if (!/^https:\/\/([^.]+\.)?novelai\.net\/image(\/|$)/.test(href)) throw new Error("Ouvrez l'éditeur d'images NovelAI.");
    const editors = [...document.querySelectorAll('textarea,[contenteditable="true"],[contenteditable="plaintext-only"]')]
      .filter(e => visible(e) && !e.disabled && !e.readOnly
        && !e.closest('#nai-bridge-root,#nai-bridge-panel,#nai-bridge-bar')
        && !e.closest('[role="dialog"],[aria-modal="true"]')
        && !e.parentElement?.closest('[contenteditable="true"],[contenteditable="plaintext-only"]'));
    if (!editors.length) throw new Error("Aucun champ visible. Connectez-vous et ouvrez l'éditeur.");
    const token = Math.random().toString(16).slice(2) + Date.now().toString(16);
    window.__naiAssistantSnapshot = { token, editors, read: readEditor, href };
    lastSnapshot = {
      token,
      editors: editors.map((e, index) => ({
        index,
        label: (e.getAttribute("aria-label") || e.getAttribute("placeholder") || e.getAttribute("data-placeholder") || e.querySelector("[data-placeholder]")?.getAttribute("data-placeholder") || "").slice(0, 100),
        text: readEditor(e) || ""
      }))
    };
    return lastSnapshot;
  }
  function selectAll(e) {
    const r = document.createRange();
    r.selectNodeContents(e);
    const sel = window.getSelection();
    sel.removeAllRanges();
    sel.addRange(r);
  }
  function writeEditor(e, text) {
    e.focus();
    if (e.tagName === "TEXTAREA" || e.tagName === "INPUT") {
      const proto = e.tagName === "TEXTAREA" ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      const desc = Object.getOwnPropertyDescriptor(proto, "value");
      if (desc && desc.set) desc.set.call(e, text);
      else e.value = text;
      e.dispatchEvent(new InputEvent("input", { bubbles: true, cancelable: true, inputType: "insertReplacementText", data: text }));
      e.dispatchEvent(new Event("input", { bubbles: true }));
      e.dispatchEvent(new Event("change", { bubbles: true }));
      return;
    }
    const tryInsert = () => {
      try {
        selectAll(e);
        document.execCommand("selectAll", false, undefined);
        document.execCommand("insertText", false, text);
      } catch (_) {}
    };
    tryInsert();
    if ((readEditor(e) || "").trim() === (text || "").trim()) return;
    try {
      selectAll(e);
      document.execCommand("delete", false, undefined);
      document.execCommand("insertText", false, text);
    } catch (_) {}
    if ((readEditor(e) || "").trim() === (text || "").trim()) return;
    try {
      selectAll(e);
      const ev = new InputEvent("beforeinput", { bubbles: true, cancelable: true, inputType: "insertReplacementText", data: text });
      e.dispatchEvent(ev);
      if ((readEditor(e) || "").trim() !== (text || "").trim()) {
        const dt = new DataTransfer();
        dt.setData("text/plain", text);
        e.dispatchEvent(new ClipboardEvent("paste", { bubbles: true, cancelable: true, clipboardData: dt }));
      }
    } catch (_) {}
    e.dispatchEvent(new InputEvent("input", { bubbles: true, inputType: "insertReplacementText", data: text }));
  }
  function applyProposal(p) {

    const s = window.__naiAssistantSnapshot;
    if (!s || s.token !== p.token || s.href !== location.href) throw new Error("La page a changé. Rouvrez l'assistant.");
    const e = s.editors[p.index];
    const original = p.original;
    if (!e || !e.isConnected || !e.getClientRects().length || e.disabled || e.readOnly || (s.read(e) || "") !== original)
      throw new Error("Insertion non confirmée (champ ou page modifié).");
    writeEditor(e, p.text);
    if ((s.read(e) || "").trim() !== (p.text || "").trim()) throw new Error("Insertion non confirmée (champ ou page modifié). Le prompt a été copié : collez-le manuellement.");
  }
  async function addCharacterSlots(cast) {
    const sleep = ms => new Promise(r => setTimeout(r, ms));
    const text = e => (e.innerText || e.textContent || "").trim();
    const vis = e => e.getClientRects().length > 0;
    let added = 0;
    for (const gender of cast) {
      const header = [...document.querySelectorAll("div,span,p,h2,h3,label")].find(e => /^character prompts$/i.test(text(e)) && vis(e));
      if (!header) return "section Character Prompts introuvable";
      const row = header.parentElement;
      const plus = [...(row ? row.querySelectorAll("button") : [])].find(b => /\+|add/i.test((b.getAttribute("aria-label") || "") + text(b)))
        || [...document.querySelectorAll("button")].find(b => vis(b) && text(b) === "+");
      if (!plus) return "bouton + introuvable";
      plus.click();
      await sleep(300);
      const opt = [...document.querySelectorAll('button,[role="menuitem"],div,span')].find(e => vis(e) && text(e) === gender);
      if (!opt) return "option " + gender + " introuvable";
      (opt.closest('button,[role="menuitem"]') || opt).click();
      await sleep(250);
      added++;
    }
    return added + " champ(s) Character ajouté(s)";
  }
  function parseCast(request) {
    let girls = 0, boys = 0, others = 0;
    for (const m of request.matchAll(/(\d+)\s*(?:girl|girls|fille|femmes?|female)/gi)) girls += parseInt(m[1], 10);
    for (const m of request.matchAll(/(\d+)\s*(?:boy|boys|garçon|garcon|homme|male)/gi)) boys += parseInt(m[1], 10);
    if (girls === 0 && /\b(girl|fille|female|femme)\b/i.test(request)) girls = 1;
    if (boys === 0 && /\b(boy|garçon|garcon|male|homme)\b/i.test(request)) boys = 1;
    const cm = request.match(/(\d+)\s*personnages?/i);
    if (cm) others = Math.max(0, parseInt(cm[1], 10) - girls - boys);
    const names = [];
    for (let i = 0; i < girls; i++) names.push("Female");
    for (let i = 0; i < boys; i++) names.push("Male");
    for (let i = 0; i < others; i++) names.push("Other");
    return names;
  }

  function el(tag, attrs, ...children) {
    const n = document.createElement(tag);
    if (attrs) for (const [k, v] of Object.entries(attrs)) {
      if (k === "text") n.textContent = v;
      else if (k === "html") n.innerHTML = v;
      else if (k.startsWith("on") && typeof v === "function") n.addEventListener(k.slice(2), v);
      else if (v === false || v == null) {}
      else if (v === true) n.setAttribute(k, "");
      else n.setAttribute(k, v);
    }
    for (const c of children) if (c) n.append(c);
    return n;
  }
  function say(who, message, cls) {
    const chat = document.getElementById("nai-bridge-chat");
    if (!chat) return;
    chat.append(el("div", { class: "nai-who " + (cls || "bot"), text: who }), el("div", { text: message }));
    chat.scrollTop = chat.scrollHeight;
  }
  function setStatus(t) { const s = document.getElementById("nai-bridge-status"); if (s) s.textContent = t; }
  function setPageInfo(snap) {
    const s = document.getElementById("nai-bridge-page");
    if (s && snap) s.textContent = `${snap.editors.length} champ(s) détecté(s) • ${snap.editors.filter(x => x.text && x.text.trim()).length} rempli(s)`;
  }
  function currentModel() { const sel = document.getElementById("nai-bridge-models"); return sel && sel.value; }
  function selectedInstalled() {
    const name = currentModel();
    const m = models.find(x => x.name === name);
    return m && m.bytes != null;
  }
  function fillModels(list, pref) {
    models = list || [];
    preferred = pref || preferred;
    const sel = document.getElementById("nai-bridge-models");
    if (!sel) return;
    sel.replaceChildren();
    for (const m of models) sel.append(el("option", { value: m.name, text: m.label || m.name }));
    if (preferred && models.some(m => m.name === preferred)) sel.value = preferred;
    else {
      const last = [...models].reverse().find(m => m.bytes != null);
      if (last) sel.value = last.name;
    }
  }
  function showProposal(p) {
    proposal = p;
    const box = document.getElementById("nai-bridge-proposal");
    const area = document.getElementById("nai-bridge-output");
    const label = document.getElementById("nai-bridge-proposal-label");
    if (!p) { box.style.display = "none"; if (area) area.value = ""; if (label) label.textContent = "Aucune modification proposée"; return; }
    box.style.display = "block";
    area.value = p.text;
    label.textContent = "Proposition • champ " + (p.index + 1);
  }
  function updateControls() {
    const installed = selectedInstalled();
    const ids = ["nai-bridge-send", "nai-bridge-edit", "nai-bridge-analyze"];
    for (const id of ids) { const b = document.getElementById(id); if (b) b.disabled = busy || !connected || !installed; }
    const inst = document.getElementById("nai-bridge-install");
    if (inst) inst.disabled = busy || !connected || !currentModel() || installed;
    const stop = document.getElementById("nai-bridge-stop");
    if (stop) stop.disabled = !busy;
    const apply = document.getElementById("nai-bridge-apply");
    if (apply) apply.disabled = busy || !proposal;
    const refresh = document.getElementById("nai-bridge-refresh");
    if (refresh) refresh.disabled = busy;
    const modelsEl = document.getElementById("nai-bridge-models");
    if (modelsEl) modelsEl.disabled = busy;
  }

  async function refresh() {
    hookReceive();
    setStatus("Connexion à Ollama…");
    try {
      const r = await invoke("ollama_refresh");
      connected = !!r.connected;
      fillModels(r.models, r.preferred);
      setStatus(r.status || (connected ? "Ollama connecté." : "Ollama indisponible."));
    } catch (e) {
      connected = false;
      setStatus(String(e));
    }
    updateControls();
  }
  async function install() {
    const model = currentModel();
    if (!model) return;
    busy = true; updateControls();
    try {
      const r = await invoke("ollama_install", { model });
      connected = !!r.connected;
      fillModels(r.models, r.preferred);
      setStatus(r.status || "Modèle installé.");
    } catch (e) { setStatus("Erreur : " + e); say("Assistant", String(e)); }
    finally { busy = false; updateControls(); }
  }
  async function analyze() {
    busy = true; updateControls();
    try {
      const snap = snapshot(); setPageInfo(snap);
      const r = await invoke("ollama_analyze", { snapshot: snap, model: currentModel(), user: "", online: document.getElementById("nai-bridge-online").checked });
      if (r.pageSummary) say("Page NovelAI", r.pageSummary, "page");
      if (r.reply) say("Assistant", r.reply);
      setStatus(r.status || "");
      started = !!r.started;
      showProposal(null);
    } catch (e) { setStatus("Erreur : " + e); say("Assistant", String(e)); }
    finally { busy = false; updateControls(); }
  }
  function wantsEdit(user, force) {
    return force || /(?:modifi\w*|corrig\w*|amélior\w*|amelior\w*|ajout\w*|retir\w*|supprim\w*|remplac\w*|chang\w*|optimis\w*|réécri\w*|reecri\w*|enlev\w*|vire\w*|rewrite|edit|improve|change|remove|delete|ne met pas|pas de tag|français|francais)\b/i.test(user)
      || (!isQuestion(user) && /(?:\bmets?[- ](?:lui|leur|la|le|les)\b|\b(?:lui|leur) (?:mettre|mets|met|donner|enfiler)\b|habill|déguis|deguis|\benfile|\bdonne[- ](?:lui|leur)\b|\bwear\b|put (?:her|him|them) in|dress (?:her|him|them)|déshabill|deshabill|(?:^|[^\w-])nue?(?![\w-])|\bnude\b)/i.test(user));
  }
  // Questions ("que penses-tu de sa tenue ?", "porte-t-elle un chapeau ?") go to the chat, never to a clothing edit.
  function isQuestion(user) {
    const r = user.replace(/^\s*(?:est-ce que |est ce que )?(?:tu peux|tu pourrais|peux-tu|pourrais-tu|can you|could you|please|stp|svp)\s*,?\s*/i, "");
    return /^\s*(?:que|qu['’]|quoi|quel\w*|est-ce|est ce|décri|decri|explique|analyse|pourquoi|comment|combien|what|which|why|how|describe|explain|is she|is he|does she|does he|do you)(?![\wà-ÿ])/i.test(r)
      || /[a-zà-ÿ]+-t-(?:elle|il|on)\b|\bporte-(?:elle|il)\b/i.test(r)
      || /(?:^|[^\wà-ÿ])(?:garde|garder|conserve|keep)(?![\wà-ÿ])/i.test(r);
  }
  async function sendUser(forceEdit) {
    const box = document.getElementById("nai-bridge-input");
    const user = (box.value || "").trim();
    if (!user) { if (forceEdit) setStatus("Écris d’abord la modification souhaitée."); return; }
    box.value = "";
    say("Toi", user, "you");
    if (wantsEdit(user, forceEdit)) await editUser(user);
    else await chatUser(user);
  }
  async function chatUser(user) {
    busy = true; updateControls();
    try {
      const snap = snapshot(); setPageInfo(snap);
      const r = await invoke("ollama_chat", { snapshot: snap, model: currentModel(), user, online: document.getElementById("nai-bridge-online").checked });
      if (r.reply) say("Assistant", r.reply);
      setStatus(r.status || "");
      showProposal(r.proposal || null);
    } catch (e) { setStatus("Erreur : " + e); say("Assistant", String(e)); }
    finally { busy = false; updateControls(); }
  }
  async function editUser(user) {
    busy = true; updateControls();
    try {
      let snap = snapshot(); setPageInfo(snap);
      const cast = parseCast(user);
      if (cast.length >= 2) {
        setStatus("Ajout des personnages…");
        const added = await addCharacterSlots(cast);
        say("Assistant", "Personnages ajoutés dans NovelAI : " + cast.join(", ") + ". " + added);
        snap = snapshot(); setPageInfo(snap);
      }
      showProposal(null);
      let index = -1;
      const match = user.match(/\bchamp\s*#?\s*(\d+)\b/i);
      if (match) index = parseInt(match[1], 10) - 1;
      if (index < 0 && snap.editors.length === 1) index = snap.editors[0].index;
      if (index < 0) index = await pickField(snap);
      if (index < 0) { setStatus("Modification annulée."); return; }
      setStatus("Préparation du champ " + (index + 1) + "…");
      const r = await invoke("ollama_edit", { snapshot: snap, model: currentModel(), user, index });
      if (r.assistant) say("Assistant", r.assistant);
      setStatus(r.status || "");
      showProposal(r.proposal || null);
    } catch (e) {
      setStatus("Erreur : " + e);
      say("Assistant", String(e));
      if (proposal && proposal.text) { try { await navigator.clipboard.writeText(proposal.text); } catch {} }
    }
    finally { busy = false; updateControls(); }
  }
  function pickField(snap) {
    return new Promise(resolve => {
      const existing = document.getElementById("nai-bridge-pick");
      if (existing) existing.remove();
      const list = el("select", { size: Math.min(8, snap.editors.length) });
      snap.editors.forEach((ed, i) => {
        const sample = (ed.text || "").replace(/\n/g, " ").trim();
        list.append(el("option", { value: String(ed.index), text: `Champ ${ed.index + 1} — ${ed.label} ${sample.length > 80 ? sample.slice(0, 80) + "…" : sample}` }));
        if (i === 0) list.value = String(ed.index);
      });
      const box = el("div", { id: "nai-bridge-pick", style: "background:#241c22;border:1px solid #ff713e;border-radius:8px;padding:8px" },
        el("div", { text: "Choisis un champ. Les autres prompts ne seront pas envoyés au modèle pour cette modification." }),
        list,
        el("div", { style: "display:flex;gap:6px;margin-top:6px" },
          el("button", { type: "button", text: "Préparer la modification", onclick: () => { box.remove(); resolve(parseInt(list.value, 10)); } }),
          el("button", { type: "button", text: "Annuler", onclick: () => { box.remove(); resolve(-1); } })
        )
      );
      document.getElementById("nai-bridge-panel").insertBefore(box, document.getElementById("nai-bridge-proposal"));
    });
  }
  async function apply() {
    const area = document.getElementById("nai-bridge-output");
    if (!proposal) return;
    const next = { ...proposal, text: area.value };
    try {
      applyProposal(next);
      setStatus("Proposition appliquée dans NovelAI.");
      showProposal(null);
    } catch (e) {
      try { await navigator.clipboard.writeText(next.text || ""); } catch {}
      setStatus(String(e));
      say("Assistant", String(e));
    }
  }

  function isNovelAiPage() {
    return /^https:\/\/([^.]+\.)?novelai\.net(\/|$)/.test(location.href);
  }
  let panelOpen = true;
  function setPanelOpen(open) {
    const panel = document.getElementById("nai-bridge-panel");
    const toggle = document.getElementById("nai-bridge-toggle");
    if (!panel) return false;
    panel.hidden = !open;
    panelOpen = open;
    document.documentElement.style.paddingRight = open ? "360px" : "";
    if (toggle) toggle.style.right = open ? "372px" : "12px";
    return true;
  }
  function mount() {
    if (!isNovelAiPage()) {
      const stale = document.getElementById("nai-bridge-root");
      if (stale) stale.remove();
      document.documentElement.style.paddingRight = "";
      return;
    }
    hookReceive();
    if (document.getElementById("nai-bridge-root")) {
      const bar = document.getElementById("nai-bridge-progress");
      if (bar) bar.value = 0;
      setStatus("");
      updateControls();
      refresh();
      return;
    }
    if (!document.body) return;
    const style = el("style", { text: CSS });
    const back = el("button", { id: "nai-bridge-gallery", type: "button", text: "← Galerie" });
    back.addEventListener("click", () => invoke("gallery").catch(() => {}));
    const toggle = el("button", { id: "nai-bridge-toggle", type: "button", text: "✦ Assistant Ollama" });
    const panel = el("div", { id: "nai-bridge-panel" },
      el("h1", { text: "Assistant Ollama" }),
      el("select", { id: "nai-bridge-models", onchange: () => { invoke("ollama_preferred", { model: currentModel() }).catch(() => {}); updateControls(); } }),
      el("div", { id: "nai-bridge-toolbar" },
        el("button", { id: "nai-bridge-refresh", type: "button", text: "Actualiser", onclick: () => refresh() }),
        el("button", { id: "nai-bridge-install", type: "button", text: "Télécharger", onclick: () => install() }),
        el("button", { id: "nai-bridge-analyze", type: "button", text: "Analyser la page", onclick: () => analyze() }),
        el("button", { id: "nai-bridge-gear", type: "button", text: "Réglages", onclick: () => {
          const box = document.getElementById("nai-bridge-settings");
          box.style.display = box.style.display === "block" ? "none" : "block";
        } })
      ),
      el("progress", { id: "nai-bridge-progress", max: "100", value: "0" }),
      el("div", { id: "nai-bridge-settings" },
        el("label", { text: "Recherche Internet " }, el("input", { id: "nai-bridge-online", type: "checkbox" })),
        el("div", { style: "font-size:11px;color:#aaa;margin-top:6px", text: "L'adresse Ollama et la clé Web Search se règlent dans la fenêtre principale, Réglages. Pour un PC : OLLAMA_HOST=0.0.0.0 ollama serve" })
      ),
      el("div", { id: "nai-bridge-page", text: "Ouvrez l'éditeur /image pour détecter les champs." }),
      el("div", { id: "nai-bridge-chat" }),
      el("div", { id: "nai-bridge-proposal" },
        el("div", { id: "nai-bridge-proposal-label", text: "Aucune modification proposée" }),
        el("textarea", { id: "nai-bridge-output" }),
        el("div", { id: "nai-bridge-toolbar" },
          el("button", { id: "nai-bridge-apply", type: "button", text: "Appliquer dans NovelAI", onclick: () => apply() }),
          el("button", { type: "button", text: "Copier", onclick: async () => {
            const t = document.getElementById("nai-bridge-output").value;
            try { await navigator.clipboard.writeText(t); setStatus("Proposition copiée."); } catch { setStatus("Copie impossible."); }
          } })
        )
      ),
      el("textarea", { id: "nai-bridge-input", placeholder: "Demande ou modification…", rows: "3" }),
      el("div", { id: "nai-bridge-toolbar" },
        el("button", { id: "nai-bridge-send", type: "button", text: "Envoyer", onclick: () => sendUser(false) }),
        el("button", { id: "nai-bridge-edit", type: "button", text: "Modifier les champs", onclick: () => sendUser(true) }),
        el("button", { id: "nai-bridge-stop", type: "button", text: "Arrêter", onclick: () => invoke("ollama_stop").catch(() => {}) })
      ),
      el("div", { id: "nai-bridge-status", text: "Assistant prêt." }),
      el("div", { id: "nai-bridge-sources" })
    );
    const root = el("div", { id: "nai-bridge-root" }, style, back, toggle, panel);
    toggle.addEventListener("click", () => setPanelOpen(panel.hidden));
    document.body.append(root);
    setPanelOpen(true);
    document.getElementById("nai-bridge-input").addEventListener("keydown", ev => {
      if (ev.key === "Enter" && !ev.shiftKey) { ev.preventDefault(); sendUser(false); }
    });
    updateControls();
    refresh();
  }

  window.__naiBridgeMountAssistant = mount;
  window.__naiBridgeToggleAssistant = function() {
    if (!isNovelAiPage()) return false;
    hookReceive();
    mount();
    const panel = document.getElementById("nai-bridge-panel");
    if (!panel) return false;
    setPanelOpen(panel.hidden);
    return true;
  };
  const start = () => { try { if (!isNovelAiPage()) return; hookReceive(); mount(); } catch (_) {} };
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start);
  else start();
  window.addEventListener("load", start);
  const mo = new MutationObserver(() => { if (isNovelAiPage() && document.body && !document.getElementById("nai-bridge-root")) start(); });
  try { mo.observe(document.documentElement || document, { childList: true, subtree: true }); } catch (_) {}
  let tries = 0;
  const tick = setInterval(() => {
    tries += 1;
    if (!isNovelAiPage() || document.getElementById("nai-bridge-root") || tries > 40) clearInterval(tick);
    else start();
  }, 250);
})();

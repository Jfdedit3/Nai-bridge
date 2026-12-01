let requestId = 0;
const pending = new Map();
function send(obj) {
  const payload = JSON.stringify(obj);
  if (window.external && window.external.sendMessage) window.external.sendMessage(payload);
  else throw new Error("Pont de l'application indisponible.");
}
const invoke = (cmd, args = {}) => new Promise((resolve, reject) => {
  const request = ++requestId;
  pending.set(request, { resolve, reject });
  send({ request, cmd, args });
});
function onHostMessage(raw) {
  const data = typeof raw === "string" ? JSON.parse(raw) : raw;
  if (data.progress !== undefined) {
    document.getElementById("status").textContent = `${data.progress}/50 PNG valides • Recherche en cours…`;
    return;
  }
  const waiter = pending.get(data.request);
  if (!waiter) return;
  pending.delete(data.request);
  if (data.error) waiter.reject(data.error);
  else waiter.resolve(data.result);
}
if (window.external && window.external.receiveMessage) window.external.receiveMessage(onHostMessage);
const $ = id => document.getElementById(id);
let cursors = [0], page = 0, current = [], busy = false, serial = 0, favoritesOnly = false, ready = false;
let favorites;
try { favorites = JSON.parse(localStorage.getItem("favorites") || "{}"); } catch { favorites = {}; }
const status = text => { $("status").textContent = text; };
const run = async fn => { try { await fn(); } catch (e) { status(String(e)); } };

function render() {
  $("page").textContent = String(page + 1);
  $("gallery").replaceChildren();
  for (const item of favoritesOnly ? Object.values(favorites) : current) {
    const card = document.createElement("article"), img = document.createElement("img"), foot = document.createElement("footer"), label = document.createElement("span");
    img.src = item.preview; img.loading = "lazy"; img.alt = `NovelAI ${item.id}`;
    label.textContent = `#${item.id}${item.modifiedException ? " • Modifié (compte vérifié)" : ""}`;
    foot.append(label);
    for (const [text, fn] of [
      [favorites[item.id] ? "★" : "☆", () => { if (favorites[item.id]) delete favorites[item.id]; else favorites[item.id] = item; localStorage.setItem("favorites", JSON.stringify(favorites)); render(); }],
      ["Importer", () => run(async () => { await invoke("import_image", { id: item.id }); status("Import envoyé. Si NovelAI charge encore, attendez puis réessayez."); })],
      ["↓", () => run(async () => status(await invoke("download", { id: item.id })))]
    ]) { const b = document.createElement("button"); b.textContent = text; b.onclick = fn; foot.append(b); }
    card.append(img, foot); $("gallery").append(card);
  }
}
async function load() {
  const ticket = ++serial; busy = true; favoritesOnly = false; status("Recherche : collecte de 50 PNG valides…");
  try {
    const result = await invoke("search", { cursor: cursors[page] || 0, medium: $("medium").value });
    if (ticket !== serial) return;
    current = result.items; cursors[page + 1] = result.cursor;
    status(`${current.length}/50 valides${result.exhausted ? " • Fin des résultats" : ""}`);
    render();
  } catch (e) { if (ticket === serial) status(String(e)); }
  finally { if (ticket === serial) busy = false; }
}

function updateAgeForm() {
  const birth = $("birth").value;
  const adult = !!birth && (Date.now() - new Date(birth).getTime()) >= 18 * 365.25 * 24 * 3600 * 1000;
  $("age-accept").disabled = !($("attest").checked && adult);
  $("age-error").textContent = birth && !adult ? "Accès refusé : âge inférieur à 18 ans." : "";
}
$("birth").addEventListener("input", updateAgeForm);
$("attest").addEventListener("change", updateAgeForm);
$("age-form").onsubmit = e => {
  e.preventDefault();
  run(async () => {
    await invoke("age_confirm", { birth: $("birth").value, attest: $("attest").checked });
    $("age-gate").hidden = true;
    status("Confirmation enregistrée localement pour 30 jours.");
  });
};
$("age-quit").onclick = () => run(() => invoke("quit"));
$("search").onclick = load;
$("prev").onclick = () => { if (!busy && page > 0) { page--; load(); } };
$("next").onclick = () => { if (!busy && cursors[page + 1] !== undefined && cursors[page + 1] > cursors[page]) { page++; load(); } };
$("medium").onchange = async () => { await invoke("stop"); page = 0; cursors = [0]; load(); };
$("stop").onclick = () => run(async () => { await invoke("stop"); status("Arrêt demandé ; récupération des résultats déjà validés…"); });
$("studio").onclick = () => run(() => invoke("studio"));
$("import-file").onclick = () => run(async () => {
  const result = await invoke("import_file");
  if (result) status(String(result));
});
$("settings").onclick = () => run(async () => {
  const s = await invoke("get_settings");
  $("uid").value = s.userId || "";
  $("key").value = "";
  $("ollama-url").value = s.ollamaUrl || "http://127.0.0.1:11434";
  $("ollama-key").value = s.hasWebSearchKey ? "********" : "";
  $("config").showModal();
});
$("close").onclick = () => $("config").close();
$("favorites").onclick = () => { favoritesOnly = !favoritesOnly; render(); status(favoritesOnly ? "Favoris • import depuis le cache PNG original." : "Galerie"); };
$("settings-form").onsubmit = e => {
  e.preventDefault();
  run(async () => {
    await invoke("save_credentials", { userId: $("uid").value, apiKey: $("key").value });
    await invoke("save_settings", { ollamaUrl: $("ollama-url").value, ollamaWebSearchKey: $("ollama-key").value });
    $("key").value = "";
    $("config").close();
    status("Réglages enregistrés dans ~/.config/nai-bridge.");
  });
};
$("updates").onclick = () => run(async () => status(await invoke("check_update")));
$("reset-age").onclick = () => run(() => invoke("age_reset"));

(async () => {
  const s = await invoke("ready");
  ready = true;
  if (s.version) $("version").textContent = "v" + s.version;
  if (!s.ageConfirmed) $("age-gate").hidden = false;
  else if (!s.credentialsConfigured) status("Ouvrez Réglages pour entrer votre User ID et votre clé API Rule34.");
})().catch(e => status(String(e)));

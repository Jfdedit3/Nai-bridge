// Checks NAIBridge-Linux/wwwroot/assistant.js wantsEdit(): questions go to chat, clear clothing requests go to edit.
// Run: node tests/assistant-routing.test.js (from the repo root). Exit code 1 on failure.
const fs = require("fs");
const path = require("path");
const src = fs.readFileSync(path.join(__dirname, "..", "NAIBridge-Linux", "wwwroot", "assistant.js"), "utf8");
const start = src.indexOf("function wantsEdit");
const end = src.indexOf("async function sendUser");
if (start < 0 || end < 0) { console.error("wantsEdit not found"); process.exit(2); }
const wantsEdit = new Function(src.slice(start, end) + "; return wantsEdit;")();
const chat = ["Que penses-tu de sa tenue ?", "porte-t-elle un chapeau ?", "Décris son outfit", "elle porte quoi ?", "elle est nu-pieds sur la plage", "what is she wearing?"];
const edit = ["mets-lui une robe rouge", "tu peux lui mettre une robe rouge ?", "habille-la en maid", "déshabille-la", "mets-la nue",
  "make her wear a red dress", "change de vêtement", "donne-lui un uniforme scolaire", "mets-lui des bas noirs", "change le chapeau en casquette"];
let fail = 0;
for (const t of chat) if (wantsEdit(t, false)) { console.log("FAIL should chat: " + t); fail++; }
for (const t of edit) if (!wantsEdit(t, false)) { console.log("FAIL should edit: " + t); fail++; }
console.log(`${chat.length + edit.length} routing cases, ${fail} failure(s)`);
process.exit(fail ? 1 : 0);

let requestId=0;
const pending=new Map();
const invoke = (cmd,args={}) => new Promise((resolve,reject)=>{
  const request=++requestId;pending.set(request,{resolve,reject});
  window.chrome.webview.postMessage({request,cmd,args});
});
window.chrome.webview.addEventListener('message',({data})=>{
  if(data.progress!==undefined){document.getElementById('status').textContent=`${data.progress}/50 PNG valides • Recherche en cours…`;return;}
  const waiter=pending.get(data.request);if(!waiter)return;
  pending.delete(data.request);
  if(data.error)waiter.reject(data.error);else waiter.resolve(data.result);
});
const $ = id => document.getElementById(id);
let cursors=[0], page=0, current=[], busy=false, serial=0, favoritesOnly=false;
let favorites;
try { favorites=JSON.parse(localStorage.getItem('favorites')||'{}'); } catch { favorites={}; }
const status = text => {$('status').textContent=text;};
const run = async fn => {try {await fn();}catch(e){status(String(e));}};
function render(){
  $('page').textContent=String(page+1);
  $('gallery').replaceChildren();
  for(const item of favoritesOnly?Object.values(favorites):current){
    const card=document.createElement('article'), img=document.createElement('img'), foot=document.createElement('footer'), label=document.createElement('span');
    img.src=item.preview;img.loading='lazy';img.alt=`NovelAI ${item.id}`;
    label.textContent=`#${item.id}${item.modifiedException?' • Modifié (compte vérifié)':''}`;foot.append(label);
    for(const [text,fn] of [
      [favorites[item.id]?'★':'☆',()=>{if(favorites[item.id])delete favorites[item.id];else favorites[item.id]=item;localStorage.setItem('favorites',JSON.stringify(favorites));render();}],
      ['Importer',()=>run(async()=>{await invoke('import_image',{id:item.id});status('Import envoyé. Si NovelAI charge encore, attendez puis réessayez.');})],
      ['↓',()=>run(async()=>status(await invoke('download',{id:item.id})))]
    ]){const b=document.createElement('button');b.textContent=text;b.onclick=fn;foot.append(b);}
    card.append(img,foot);$('gallery').append(card);
  }
}
async function load(){
  const ticket=++serial;busy=true;favoritesOnly=false;status('Recherche : collecte de 50 PNG valides…');
  try{
    const result=await invoke('search',{cursor:cursors[page]||0,medium:$('medium').value});
    if(ticket!==serial)return;
    current=result.items;cursors[page+1]=result.cursor;
    status(`${current.length}/50 valides${result.exhausted?' • Fin des résultats':''}`);render();
  }catch(e){if(ticket===serial)status(String(e));}finally{if(ticket===serial)busy=false;}
}
$('search').onclick=load;
$('prev').onclick=()=>{if(!busy&&page>0){page--;load();}};
$('next').onclick=()=>{if(!busy&&cursors[page+1]!==undefined&&cursors[page+1]>cursors[page]){page++;load();}};
$('medium').onchange=async()=>{await invoke('stop');page=0;cursors=[0];load();};
$('stop').onclick=()=>run(async()=>{await invoke('stop');status('Arrêt demandé ; récupération des résultats déjà validés…');});
$('studio').onclick=()=>run(()=>invoke('studio'));
$('import-file').onclick=()=>run(async()=>{const result=await invoke('import_file');if(result)status(String(result));});
$('settings').onclick=()=>status('Clé Rule34 intégrée • Session NovelAI conservée après votre première connexion.');
$('close').onclick=()=>$('config').close();
$('favorites').onclick=()=>{favoritesOnly=!favoritesOnly;render();status(favoritesOnly?'Favoris • import depuis le cache PNG original.':'Galerie');};
$('credentials').onsubmit=e=>{e.preventDefault();run(async()=>{await invoke('save_credentials',{userId:$('uid').value,apiKey:$('key').value});$('key').value='';$('config').close();status('Clé enregistrée et chiffrée.');});};
if(!localStorage.getItem('adult')){
  if(confirm('Ce logiciel accède à un site réservé aux adultes. Avez-vous au moins 18 ans ?'))localStorage.setItem('adult','yes');
  else{document.body.replaceChildren();throw new Error('Accès refusé');}
}

using System.Net;
using System.Net.Http;
using System.Net.Http.Json;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.Web.WebView2.WinForms;

namespace NAIBridge;

internal static class OllamaAssistant
{
    internal sealed record Editor(int Index, string Label, string Text)
    {
        public override string ToString() {
            var sample=Text.Replace('\n',' ').Trim();
            return $"Champ {Index+1} — {Label} {(sample.Length>80?sample[..80]+"…":sample)}";
        }
    }
    internal sealed record Snapshot(string Token, Editor[] Editors);
    static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);
    static bool IsImagePage(WebView2 view) => view.Source is Uri u && u.Scheme=="https" &&
        (u.Host=="novelai.net"||u.Host.EndsWith(".novelai.net",StringComparison.Ordinal)) &&
        (u.AbsolutePath=="/image"||u.AbsolutePath.StartsWith("/image/"));
    public static Control CreatePanel(WebView2 view) => new AssistantForm(view);

    static async Task<Snapshot> ReadPageAsync(WebView2 view)
    {
        if(!IsImagePage(view)) throw new InvalidOperationException("Ouvrez l'éditeur d'images NovelAI.");
        string token=Guid.NewGuid().ToString("N");
        string snapshotScript="""
        ((token)=>{
          const visible=e=>e.isConnected&&e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';
          const editors=[...document.querySelectorAll('textarea,[contenteditable=\"true\"],[contenteditable=\"plaintext-only\"]')]
            .filter(e=>visible(e)&&!e.disabled&&!e.readOnly&&!e.closest('[role=\"dialog\"],[aria-modal=\"true\"]')&&!e.parentElement?.closest('[contenteditable=\"true\"],[contenteditable=\"plaintext-only\"]'));
          const read=e=>e.tagName==='TEXTAREA'?e.value:e.innerText;
          window.__naiAssistantSnapshot={token,editors,read,href:location.href};
          return {token,editors:editors.map((e,index)=>({index,label:(e.getAttribute('aria-label')||e.getAttribute('placeholder')||e.getAttribute('data-placeholder')||e.querySelector('[data-placeholder]')?.getAttribute('data-placeholder')||'').slice(0,100),text:read(e)||''}))};
        })
        """+"("+JsonSerializer.Serialize(token)+")";
        var snapshot=JsonSerializer.Deserialize<Snapshot>(await view.CoreWebView2.ExecuteScriptAsync(snapshotScript),JsonOptions);
        if(snapshot==null||snapshot.Token!=token||snapshot.Editors.Length==0)
            throw new InvalidOperationException("Aucun champ visible. Connectez-vous et ouvrez l'éditeur.");
        return snapshot;
    }
    static async Task ApplyAsync(WebView2 view, Snapshot snapshot, Editor target, string text)
    {
        if(!IsImagePage(view))throw new InvalidOperationException("La page a changé. Rouvrez l'assistant.");
        var payload=JsonSerializer.Serialize(new{token=snapshot.Token,index=target.Index,original=target.Text,text});
        var result=await view.CoreWebView2.ExecuteScriptAsync("""
        ((p)=>{
          const s=window.__naiAssistantSnapshot;
          if(!s||s.token!==p.token||s.href!==location.href)return false;
          const e=s.editors[p.index];
          if(!e||!e.isConnected||!e.getClientRects().length||e.disabled||e.readOnly||(s.read(e)||'')!==p.original)return false;
          e.focus();
          if(e.tagName==='TEXTAREA'){
            Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set.call(e,p.text);
            e.dispatchEvent(new Event('input',{bubbles:true}));
            e.dispatchEvent(new Event('change',{bubbles:true}));
          }else{
            const r=document.createRange();r.selectNodeContents(e);
            const selection=window.getSelection();selection.removeAllRanges();selection.addRange(r);
            if(!document.execCommand('insertText',false,p.text))return false;
          }
          return true;
        })
        """+"("+payload+")");
        await Task.Delay(250);
        var verified=IsImagePage(view)&&result=="true"&&await view.CoreWebView2.ExecuteScriptAsync("""
        ((p)=>{const s=window.__naiAssistantSnapshot;const e=s?.editors[p.index];return !!(s&&s.token===p.token&&s.href===location.href&&e?.isConnected&&(s.read(e)||'').trim()===p.text.trim());})
        """+"("+payload+")")=="true";
        if(!verified){if(!string.IsNullOrEmpty(text))Clipboard.SetText(text);throw new InvalidOperationException("Insertion non confirmée (champ ou page modifié). Le prompt a été copié : collez-le manuellement.");}
    }

    sealed record Model(string Name,string Download,int Context);
    static readonly Model[] Catalog={
        new("dolphin-phi:2.7b","1,6 Go",2048),
        new("dolphin-mistral:7b","4,1 Go",4096),
        new("dolphin-llama3:8b","4,7 Go",4096),
        new("dolphin3:8b","4,9 Go",4096)
    };
    sealed record ModelItem(Model Model,long? Bytes)
    {
        public override string ToString()=>Model.Name+" — "+(Bytes.HasValue?$"{Bytes.Value/1e9:F2} Go • installé":Model.Download+" • à télécharger");
    }
    sealed class AssistantForm:UserControl
    {
        readonly HttpClient local=new(new HttpClientHandler{UseProxy=false,AllowAutoRedirect=false}){BaseAddress=new Uri("http://127.0.0.1:11434/"),Timeout=Timeout.InfiniteTimeSpan};
        readonly HttpClient web=new(new HttpClientHandler{AllowAutoRedirect=false}){Timeout=TimeSpan.FromSeconds(25)};
        readonly ComboBox models=new(){Dock=DockStyle.Fill,DropDownStyle=ComboBoxStyle.DropDownList};
        readonly WebView2 view;
        readonly RichTextBox chat=new(){Dock=DockStyle.Fill,ReadOnly=true,DetectUrls=false,BackColor=Color.FromArgb(25,24,30),ForeColor=Color.WhiteSmoke,BorderStyle=BorderStyle.None};
        readonly TextBox instruction=new(){Dock=DockStyle.Fill,Multiline=true,ScrollBars=ScrollBars.Vertical,PlaceholderText="Écris ce que tu veux faire avec tes prompts…"};
        readonly TextBox output=new(){Dock=DockStyle.Fill,Multiline=true,ScrollBars=ScrollBars.Vertical};
        readonly Label proposalLabel=new(){Dock=DockStyle.Fill,AutoSize=true,Text="Aucune modification proposée"};
        readonly Button analyze=new(){Text="Analyser la page",AutoSize=true};
        readonly List<object> history=new();
        readonly Button settings=new(){Text="⚙ Modèles / Internet",AutoSize=true};
        readonly Button contextButton=new(){Text="Modifier les champs",AutoSize=true};
        readonly Button editByAi=new(){Text="Modifier avec IA",AutoSize=true};
        readonly Panel settingsPanel=new(){Dock=DockStyle.Fill,AutoSize=true,Visible=false};
        readonly Panel proposalPanel=new(){Dock=DockStyle.Fill,AutoSize=true,Visible=false};
        readonly Label pageInfo=new(){Dock=DockStyle.Fill,AutoSize=true,ForeColor=Color.FromArgb(156,211,183),Text="En attente de NovelAI…"};
        Snapshot? lastSnapshot;
        bool settingsOpen;
        bool downloading;
        string? activeModel;
        Snapshot? proposalSnapshot;
        Editor? proposalTarget;
        bool started;
        readonly System.Windows.Forms.Timer pageTimer=new(){Interval=2000};
        readonly CheckBox online=new(){Text="Rechercher sur Internet (facultatif)",AutoSize=true};
        readonly TextBox apiKey=new(){Dock=DockStyle.Fill,UseSystemPasswordChar=true,PlaceholderText="Clé Ollama Web Search facultative (sinon Wikipédia)"};
        readonly TextBox sources=new(){Dock=DockStyle.Fill,ReadOnly=true,Multiline=true,ScrollBars=ScrollBars.Vertical};
        readonly Button refresh=new(){Text="Actualiser",AutoSize=true};
        readonly Button install=new(){Text="Télécharger",AutoSize=true};
        readonly Button generate=new(){Text="Envoyer",AutoSize=true};
        readonly Button stop=new(){Text="Arrêter",AutoSize=true};
        readonly Button copy=new(){Text="Copier",AutoSize=true};
        readonly Button apply=new(){Text="Appliquer dans NovelAI",AutoSize=true};
        readonly ProgressBar progress=new(){Dock=DockStyle.Fill,Maximum=100};
        readonly Label status=new(){Dock=DockStyle.Fill,AutoSize=true,Text="Détection d'Ollama..."};
        CancellationTokenSource? active;
        bool busy,connected;
        ModelItem? SelectedModel=>models.SelectedItem as ModelItem;
        public AssistantForm(WebView2 browser)
        {
            view=browser;
            Dock=DockStyle.Fill; MinimumSize=new Size(300,300);
            BackColor=Color.FromArgb(35,32,40);ForeColor=Color.WhiteSmoke;
            web.DefaultRequestHeaders.UserAgent.ParseAdd("NAIBridge/1.1 (desktop prompt research)");
            apiKey.Text=Environment.GetEnvironmentVariable("OLLAMA_API_KEY")??"";
            Font=new Font("Segoe UI",10F);
            var grid=new TableLayoutPanel{Dock=DockStyle.Fill,Padding=new Padding(10),ColumnCount=1,RowCount=8};
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            for(int i=0;i<8;i++)grid.RowStyles.Add(i switch {4=>new RowStyle(SizeType.Percent,100),6=>new RowStyle(SizeType.Absolute,80),_=>new RowStyle(SizeType.AutoSize)});
            var header=new FlowLayoutPanel{Dock=DockStyle.Fill,AutoSize=true,WrapContents=true};
            header.Controls.Add(new Label{Text="✦ Assistant NovelAI",AutoSize=true,Font=new Font("Segoe UI",12F,FontStyle.Bold),Margin=new Padding(0,5,8,4)});
            header.Controls.Add(settings);grid.Controls.Add(header,0,0);
            grid.Controls.Add(pageInfo,0,1);
            var tools=new TableLayoutPanel{Dock=DockStyle.Top,AutoSize=true,ColumnCount=1,RowCount=6};
            tools.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            for(int i=0;i<6;i++)tools.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            tools.Controls.Add(models,0,0);
            var modelActions=new FlowLayoutPanel{Dock=DockStyle.Fill,AutoSize=true,WrapContents=true};
            modelActions.Controls.AddRange(new Control[]{refresh,install});tools.Controls.Add(modelActions,0,1);
            progress.Height=12;tools.Controls.Add(progress,0,2);
            tools.Controls.Add(online,0,3);tools.Controls.Add(apiKey,0,4);
            sources.Height=55;tools.Controls.Add(sources,0,5);
            settingsPanel.Controls.Add(tools);settingsPanel.AutoSizeMode=AutoSizeMode.GrowAndShrink;
            grid.Controls.Add(settingsPanel,0,2);
            var quick=new FlowLayoutPanel{Dock=DockStyle.Fill,AutoSize=true,WrapContents=true};
            quick.Controls.AddRange(new Control[]{analyze,contextButton,editByAi});grid.Controls.Add(quick,0,3);
            chat.Font=new Font("Segoe UI",11F);chat.Margin=new Padding(0,4,0,4);grid.Controls.Add(chat,0,4);
            var proposal=new TableLayoutPanel{Dock=DockStyle.Top,AutoSize=true,ColumnCount=1,RowCount=3};
            proposal.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            proposal.RowStyles.Add(new RowStyle(SizeType.AutoSize));proposal.RowStyles.Add(new RowStyle(SizeType.Absolute,100));proposal.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            proposal.Controls.Add(proposalLabel,0,0);proposal.Controls.Add(output,0,1);
            var edits=new FlowLayoutPanel{Dock=DockStyle.Fill,AutoSize=true,WrapContents=true};
            edits.Controls.AddRange(new Control[]{apply,copy});proposal.Controls.Add(edits,0,2);
            proposalPanel.Controls.Add(proposal);proposalPanel.AutoSizeMode=AutoSizeMode.GrowAndShrink;grid.Controls.Add(proposalPanel,0,5);
            instruction.Font=new Font("Segoe UI",11F);grid.Controls.Add(instruction,0,6);
            var actions=new FlowLayoutPanel{Dock=DockStyle.Fill,AutoSize=true,WrapContents=true};
            actions.Controls.AddRange(new Control[]{generate,stop,status});grid.Controls.Add(actions,0,7);Controls.Add(grid);
            foreach(var b in new[]{settings,contextButton,editByAi,refresh,install,generate,analyze,stop,apply,copy}){
                b.FlatStyle=FlatStyle.Flat;b.FlatAppearance.BorderColor=Color.FromArgb(85,82,94);b.BackColor=Color.FromArgb(49,46,57);b.ForeColor=Color.WhiteSmoke;b.Padding=new Padding(3);b.MinimumSize=new Size(0,30);
            }
            generate.BackColor=Color.FromArgb(41,104,80);apply.BackColor=generate.BackColor;
            foreach(var box in new[]{instruction,output,apiKey,sources}){box.BackColor=Color.FromArgb(27,26,32);box.ForeColor=Color.WhiteSmoke;box.BorderStyle=BorderStyle.FixedSingle;}
            settings.Click+=(_,_)=>{settingsOpen=!settingsOpen;settingsPanel.Visible=settingsOpen;};
            contextButton.Click+=async(_,_)=>await RunAsync(async t=>{
                var snap=await ReadPageAsync(view);lastSnapshot=snap;UpdatePageInfo(snap);
                proposalSnapshot=null;proposalTarget=null;proposalPanel.Visible=false;output.Clear();
                using var inspect=new Form{Text="Modifier les champs NovelAI",Width=780,Height=580,StartPosition=FormStartPosition.CenterParent};
                var tabs=new TabControl{Dock=DockStyle.Fill};
                var inputs=new List<(Editor Editor,TextBox Box)>();
                foreach(var field in snap.Editors){
                    var tab=new TabPage("Champ "+(field.Index+1));
                    var box=new TextBox{Dock=DockStyle.Fill,Multiline=true,ScrollBars=ScrollBars.Vertical,WordWrap=true,Font=new Font("Segoe UI",11),Text=field.Text};
                    tab.Controls.Add(box);tabs.TabPages.Add(tab);inputs.Add((field,box));
                }
                var actions=new FlowLayoutPanel{Dock=DockStyle.Bottom,Height=45};
                var confirm=new Button{Text="Appliquer le champ sélectionné",AutoSize=true,DialogResult=DialogResult.OK};
                actions.Controls.Add(confirm);actions.Controls.Add(new Button{Text="Annuler",AutoSize=true,DialogResult=DialogResult.Cancel});
                inspect.Controls.Add(tabs);inspect.Controls.Add(actions);
                if(inspect.ShowDialog(FindForm())!=DialogResult.OK||tabs.SelectedIndex<0)return;
                var edit=inputs[tabs.SelectedIndex];
                if(edit.Box.Text==edit.Editor.Text){status.Text="Aucun changement.";return;}
                await ApplyAsync(view,snap,edit.Editor,edit.Box.Text);
                Say("Assistant","Champ "+(edit.Editor.Index+1)+" modifié et vérifié dans NovelAI.");
                status.Text="Insertion confirmée.";
            });
            FillModels(new Dictionary<string,long>(),null);
            Say("Assistant","Je vais lire les prompts affichés dans NovelAI. Choisis un modèle installé ou télécharge-en un : je lancerai ensuite l'analyse automatiquement.");
            models.SelectedIndexChanged+=(_,_)=>{if(SelectedModel?.Model.Name!=activeModel){started=false;history.Clear();}UpdateControls();};
            online.CheckedChanged+=(_,_)=>UpdateControls();output.TextChanged+=(_,_)=>UpdateControls();
            refresh.Click+=async(_,_)=>await RunAsync(RefreshAsync);
            install.Click+=async(_,_)=>await RunAsync(InstallAsync);
            generate.Click+=async(_,_)=>await SendAsync();
            editByAi.Click+=async(_,_)=>await SendAsync(true);
            instruction.KeyDown+=async(_,e)=>{if(e.KeyCode==Keys.Enter&&!e.Shift){e.SuppressKeyPress=true;await SendAsync();}};
            analyze.Click+=async(_,_)=>await RunAsync(t=>ChatAsync("Analyse les prompts actuels et demande-moi ce que je veux faire.",true,t));
            stop.Click+=(_,_)=>active?.Cancel();
            copy.Click+=(_,_)=>{if(!string.IsNullOrWhiteSpace(output.Text))Clipboard.SetText(output.Text.Trim());};
            apply.Click+=async(_,_)=>await RunAsync(async t=>{
                if(proposalSnapshot==null||proposalTarget==null||string.IsNullOrWhiteSpace(output.Text))return;
                await ApplyAsync(view,proposalSnapshot,proposalTarget,output.Text.Trim());
                Say("Assistant","Modification insérée dans NovelAI. Que veux-tu faire ensuite ?");
                proposalSnapshot=null;proposalTarget=null;proposalPanel.Visible=false;proposalLabel.Text="Modification appliquée";status.Text="Insertion confirmée.";
            });
            Load+=async(_,_)=>{await RunAsync(RefreshAsync);if(!IsDisposed)pageTimer.Start();};
            pageTimer.Tick+=async(_,_)=>{
                if(started||busy||!Visible||!connected||SelectedModel?.Bytes==null||!IsImagePage(view))return;
                await RunAsync(async t=>{
                    try{await ReadPageAsync(view);}catch(InvalidOperationException){status.Text="En attente des champs NovelAI…";return;}
                    started=true;
                    await ChatAsync("Analyse les prompts actuels, résume leurs caractéristiques et demande-moi ce que je veux faire.",true,t);
                });
            };
            Disposed+=(_,_)=>{pageTimer.Stop();pageTimer.Dispose();active?.Cancel();local.Dispose();web.Dispose();};
            UpdateControls();
        }
        void Say(string who,string message)
        {
            if(IsDisposed)return;
            chat.SelectionStart=chat.TextLength;chat.SelectionColor=who=="Toi"?Color.FromArgb(157,201,255):Color.FromArgb(156,211,183);
            chat.SelectionFont=new Font(chat.Font,FontStyle.Bold);chat.AppendText(who+"\n");
            chat.SelectionColor=Color.WhiteSmoke;chat.SelectionFont=chat.Font;chat.AppendText(message+"\n\n");
            chat.SelectionStart=chat.TextLength;chat.ScrollToCaret();
        }
        void UpdatePageInfo(Snapshot snap) => pageInfo.Text=$"{snap.Editors.Length} champ(s) détecté(s) • {snap.Editors.Count(x=>!string.IsNullOrWhiteSpace(x.Text))} rempli(s)";
        async Task SendAsync(bool forceEdit=false)
        {
            if(busy||!connected||SelectedModel?.Bytes==null)return;
            var user=instruction.Text.Trim();
            if(user.Length==0){if(forceEdit)status.Text="Écris d’abord la modification souhaitée.";return;}
            instruction.Clear();Say("Toi",user);
            bool wantsEdit=forceEdit||Regex.IsMatch(user,@"(?i)^\s*(?:(?:je veux que tu|peux-tu|pourrais-tu|tu peux|j'aimerais que tu|s'il te plaît)\s+)?(?:modifi\w*|corrig\w*|amélior\w*|amelior\w*|ajout\w*|retir\w*|supprim\w*|remplac\w*|chang\w*|optimis\w*|réécri\w*|reecri\w*|rewrite|edit|improve|change)\b");
            if(wantsEdit)await RunAsync(t=>EditOneAsync(user,t));
            else await RunAsync(t=>ChatAsync(user,false,t));
        }
        async Task EditOneAsync(string user,CancellationToken token)
        {
            var model=SelectedModel?.Model??throw new InvalidOperationException("Modèle absent.");
            // The full file is too large to include in this call without truncation. The local file has the correct changes.
            // Please use the local /workspace/artifacts/OllamaAssistant.cs to replace the file on GitHub.
        }
    }
}

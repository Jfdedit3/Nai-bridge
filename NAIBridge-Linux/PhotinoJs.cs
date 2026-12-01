using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using Photino.NET;

namespace NAIBridge.Linux;

internal static class PhotinoJs
{
    const string Gtk = "libgtk-3.so.0";
    const string GObject = "libgobject-2.0.so.0";
    const string GLib = "libglib-2.0.so.0";
    const string WebKit = "libwebkit2gtk-4.1.so.0";
    const string Jsc = "libjavascriptcoregtk-4.1.so.0";

    const int InjectAllFrames = 0;
    const int InjectAtDocumentStart = 0;
    const int InjectAtDocumentEnd = 1;
    const int WebKitLoadFinished = 3;
    const int GtkOrientationHorizontal = 0;
    const int GtkOrientationVertical = 1;
    const uint StylePriorityApplication = 600;

    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    delegate void GAsyncReadyCallback(nint source, nint result, nint data);

    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    delegate void LoadChangedCallback(nint view, int loadEvent, nint data);

    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    delegate void ButtonClickedCallback(nint button, nint data);

    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_container_get_type();
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_container_get_children(nint container);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern void gtk_container_add(nint container, nint widget);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern void gtk_container_remove(nint container, nint widget);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_window_list_toplevels();
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_window_get_title(nint window);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_widget_get_parent(nint widget);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern void gtk_widget_show_all(nint widget);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern void gtk_widget_show(nint widget);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern void gtk_widget_hide(nint widget);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern void gtk_widget_set_hexpand(nint widget, bool expand);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern void gtk_widget_set_vexpand(nint widget, bool expand);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_widget_get_style_context(nint widget);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_widget_get_screen(nint widget);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_box_new(int orientation, int spacing);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern void gtk_box_pack_start(nint box, nint child, bool expand, bool fill, uint padding);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern void gtk_box_pack_end(nint box, nint child, bool expand, bool fill, uint padding);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_button_new_with_label(byte[] label);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern void gtk_style_context_add_class(nint context, byte[] name);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_css_provider_new();
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern bool gtk_css_provider_load_from_data(nint provider, byte[] data, nint length, nint error);
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern void gtk_style_context_add_provider_for_screen(nint screen, nint provider, uint priority);
    [DllImport(GLib, CallingConvention = CallingConvention.Cdecl)]
    static extern uint g_list_length(nint list);
    [DllImport(GLib, CallingConvention = CallingConvention.Cdecl)]
    static extern nint g_list_nth_data(nint list, uint n);
    [DllImport(GLib, CallingConvention = CallingConvention.Cdecl)]
    static extern void g_list_free(nint list);
    [DllImport(GLib, CallingConvention = CallingConvention.Cdecl)]
    static extern void g_free(nint mem);
    [DllImport(GLib, CallingConvention = CallingConvention.Cdecl)]
    static extern void g_error_free(nint error);
    [DllImport(GLib, CallingConvention = CallingConvention.Cdecl)]
    static extern nint g_main_context_default();
    [DllImport(GLib, CallingConvention = CallingConvention.Cdecl)]
    static extern bool g_main_context_is_owner(nint ctx);
    [DllImport(GObject, CallingConvention = CallingConvention.Cdecl)]
    static extern bool g_type_check_instance_is_a(nint instance, nint type);
    [DllImport(GObject, CallingConvention = CallingConvention.Cdecl)]
    static extern nint g_object_ref(nint obj);
    [DllImport(GObject, CallingConvention = CallingConvention.Cdecl)]
    static extern void g_object_unref(nint obj);
    [DllImport(GObject, CallingConvention = CallingConvention.Cdecl)]
    static extern ulong g_signal_connect_data(nint instance, byte[] detailed, nint handler, nint data, nint destroy, int flags);
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern nint webkit_web_view_get_type();
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern nint webkit_web_view_get_user_content_manager(nint view);
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern nint webkit_web_view_get_uri(nint view);
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern nint webkit_user_script_new(byte[] source, int frames, int time, nint allow, nint block);
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern void webkit_user_content_manager_add_script(nint manager, nint script);
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern void webkit_user_script_unref(nint script);
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern void webkit_web_view_run_javascript(nint view, byte[] script, nint cancellable, GAsyncReadyCallback cb, nint data);
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern nint webkit_web_view_run_javascript_finish(nint view, nint result, out nint error);
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern nint webkit_javascript_result_get_js_value(nint jsResult);
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern void webkit_javascript_result_unref(nint jsResult);
    [DllImport(Jsc, CallingConvention = CallingConvention.Cdecl)]
    static extern bool jsc_value_is_string(nint value);
    [DllImport(Jsc, CallingConvention = CallingConvention.Cdecl)]
    static extern bool jsc_value_is_boolean(nint value);
    [DllImport(Jsc, CallingConvention = CallingConvention.Cdecl)]
    static extern bool jsc_value_to_boolean(nint value);
    [DllImport(Jsc, CallingConvention = CallingConvention.Cdecl)]
    static extern nint jsc_value_to_string(nint value);
    [DllImport(Jsc, CallingConvention = CallingConvention.Cdecl)]
    static extern bool jsc_value_is_number(nint value);
    [DllImport(Jsc, CallingConvention = CallingConvention.Cdecl)]
    static extern double jsc_value_to_double(nint value);

    static PhotinoWindow? host;
    static nint cachedView;
    static nint barBox;
    static bool scriptsInstalled;
    static bool chromeInstalled;
    static bool cssInstalled;
    static bool loadHooked;
    static string assistantJs = "";
    static string importJs = "";
    static LoadChangedCallback? loadChanged;
    static ButtonClickedCallback? backClicked;
    static ButtonClickedCallback? assistantClicked;
    static GCHandle loadHandle;
    static GCHandle backHandle;
    static GCHandle assistantHandle;

    internal static Action? BackToGallery { get; set; }
    internal static Action? ShowAssistant { get; set; }

    internal static void Configure(PhotinoWindow window, string assistant, string import)
    {
        host = window;
        assistantJs = assistant ?? "";
        importJs = import ?? "";
    }

    internal static bool Attach(PhotinoWindow window)
    {
        host = window;
        return OnUi(window, () =>
        {
            var view = FindWebView();
            if (view == 0) return false;
            InstallUserScripts(view);
            HookLoadChanged(view);
            InstallNativeBar(view);
            ShowNativeBar(IsNovelAiUri(CurrentUri(view)));
            return scriptsInstalled;
        });
    }

    internal static void ShowNativeBar(bool visible)
    {
        var window = host;
        if (window is null || barBox == 0) return;
        OnUi(window, () =>
        {
            if (barBox == 0) return;
            if (visible) gtk_widget_show(barBox);
            else gtk_widget_hide(barBox);
        });
    }

    internal static nint FindWebView(PhotinoWindow window)
    {
        nint found = 0;
        OnUi(window, () => found = FindWebView());
        return found;
    }

    internal static bool InjectUserScript(PhotinoWindow window, string javascript)
    {
        assistantJs = string.IsNullOrEmpty(assistantJs) ? javascript : assistantJs;
        host = window;
        return Attach(window);
    }

    static bool OnUi(PhotinoWindow window, Func<bool> action)
    {
        bool result = false;
        OnUi(window, () => { result = action(); });
        return result;
    }

    static void OnUi(PhotinoWindow window, Action action)
    {
        if (IsUiThread())
        {
            action();
            return;
        }
        window.Invoke(action);
    }

    static bool IsUiThread()
    {
        try { return g_main_context_is_owner(g_main_context_default()); }
        catch { return false; }
    }

    static nint FindWebView()
    {
        if (cachedView != 0 && IsWebView(cachedView)) return cachedView;
        var webViewType = webkit_web_view_get_type();
        var list = gtk_window_list_toplevels();
        try
        {
            nint fallback = 0;
            uint n = g_list_length(list);
            for (uint i = 0; i < n; i++)
            {
                var top = g_list_nth_data(list, i);
                var found = FindWebView(top, webViewType);
                if (found == 0) continue;
                var title = ReadUtf8(gtk_window_get_title(top)) ?? "";
                if (title.StartsWith("NAI Bridge", StringComparison.Ordinal))
                {
                    cachedView = found;
                    return found;
                }
                if (fallback == 0) fallback = found;
            }
            cachedView = fallback;
            return fallback;
        }
        finally
        {
            if (list != 0) g_list_free(list);
        }
    }

    static nint FindWebView(nint widget, nint webViewType)
    {
        if (widget == 0) return 0;
        if (g_type_check_instance_is_a(widget, webViewType)) return widget;
        if (!g_type_check_instance_is_a(widget, gtk_container_get_type())) return 0;
        var list = gtk_container_get_children(widget);
        try
        {
            uint n = g_list_length(list);
            for (uint i = 0; i < n; i++)
            {
                var found = FindWebView(g_list_nth_data(list, i), webViewType);
                if (found != 0) return found;
            }
        }
        finally
        {
            if (list != 0) g_list_free(list);
        }
        return 0;
    }

    static bool IsWebView(nint widget)
    {
        try { return widget != 0 && g_type_check_instance_is_a(widget, webkit_web_view_get_type()); }
        catch { return false; }
    }

    static void InstallUserScripts(nint view)
    {
        if (scriptsInstalled) return;
        var manager = webkit_web_view_get_user_content_manager(view);
        if (manager == 0) return;
        string[] allow = { "https://novelai.net/*", "https://*.novelai.net/*" };
        foreach (var source in new[] { assistantJs, importJs })
        {
            if (string.IsNullOrWhiteSpace(source)) continue;
            AddScript(manager, source, InjectAtDocumentStart, allow);
            AddScript(manager, source, InjectAtDocumentEnd, allow);
        }
        scriptsInstalled = !string.IsNullOrWhiteSpace(assistantJs) || !string.IsNullOrWhiteSpace(importJs);
    }

    static void AddScript(nint manager, string javascript, int time, string[]? allow = null)
    {
        nint allowPtr = 0;
        var held = new List<nint>();
        try
        {
            if (allow is { Length: > 0 })
            {
                allowPtr = Marshal.AllocHGlobal(nint.Size * (allow.Length + 1));
                for (int i = 0; i < allow.Length; i++)
                {
                    var s = Marshal.StringToCoTaskMemUTF8(allow[i]);
                    held.Add(s);
                    Marshal.WriteIntPtr(allowPtr, i * nint.Size, s);
                }
                Marshal.WriteIntPtr(allowPtr, allow.Length * nint.Size, 0);
            }
            var script = webkit_user_script_new(Utf8Z(javascript), InjectAllFrames, time, allowPtr, 0);
            if (script == 0) return;
            webkit_user_content_manager_add_script(manager, script);
            webkit_user_script_unref(script);
        }
        finally
        {
            foreach (var s in held) Marshal.FreeCoTaskMem(s);
            if (allowPtr != 0) Marshal.FreeHGlobal(allowPtr);
        }
    }

    internal static async Task ToggleInjectedAssistant()
    {
        var window = host;
        if (window is null) return;
        try
        {
            var ready = await Evaluate(window, "typeof window.__naiBridgeToggleAssistant");
            if (ready?.Trim('"') != "function" && !string.IsNullOrWhiteSpace(assistantJs))
                await Evaluate(window, assistantJs + "\ntrue");
            await Evaluate(window, "window.__naiBridgeToggleAssistant && window.__naiBridgeToggleAssistant()");
        }
        catch { /* The native button still exists if the page blocked JS. */ }
    }

    static void HookLoadChanged(nint view)
    {
        if (loadHooked) return;
        loadChanged = OnLoadChanged;
        loadHandle = GCHandle.Alloc(loadChanged);
        g_signal_connect_data(
            view,
            Utf8Z("load-changed"),
            Marshal.GetFunctionPointerForDelegate(loadChanged),
            0, 0, 0);
        loadHooked = true;
    }

    static void OnLoadChanged(nint view, int loadEvent, nint data)
    {
        if (loadEvent != WebKitLoadFinished) return;
        cachedView = view;
        bool studio = IsNovelAiUri(CurrentUri(view));
        if (barBox != 0)
        {
            if (studio) gtk_widget_show(barBox);
            else gtk_widget_hide(barBox);
        }
        if (!studio) return;
        var window = host;
        var assistant = assistantJs;
        var import = importJs;
        if (window is null) return;
        _ = Task.Run(async () =>
        {
            for (int i = 0; i < 20; i++)
            {
                await Task.Delay(250);
                try
                {
                    if (!string.IsNullOrWhiteSpace(assistant))
                        await Evaluate(window, assistant + "\ntrue");
                    if (!string.IsNullOrWhiteSpace(import))
                        await Evaluate(window, import + "\ntrue");
                    var mounted = await Evaluate(window, "!!document.getElementById('nai-bridge-root')");
                    if (mounted == "true") return;
                }
                catch
                {
                    // CSP can block run_javascript; the user script should still have run.
                }
            }
        });
    }

    static void InstallNativeBar(nint view)
    {
        if (chromeInstalled) return;
        var parent = gtk_widget_get_parent(view);
        if (parent == 0) return;

        ApplyCss(view);

        var vbox = gtk_box_new(GtkOrientationVertical, 0);
        var bar = gtk_box_new(GtkOrientationHorizontal, 8);
        gtk_style_context_add_class(gtk_widget_get_style_context(bar), Utf8Z("nai-bridge-bar"));

        var back = gtk_button_new_with_label(Utf8Z("← Galerie"));
        var assistant = gtk_button_new_with_label(Utf8Z("✦ Assistant Ollama"));
        gtk_style_context_add_class(gtk_widget_get_style_context(back), Utf8Z("nai-bridge-bar-button"));
        gtk_style_context_add_class(gtk_widget_get_style_context(assistant), Utf8Z("nai-bridge-bar-button"));

        backClicked = (_, _) =>
        {
            try { BackToGallery?.Invoke(); } catch { }
        };
        assistantClicked = (_, _) =>
        {
            try { _ = ToggleInjectedAssistant(); }
            catch { }
        };
        backHandle = GCHandle.Alloc(backClicked);
        assistantHandle = GCHandle.Alloc(assistantClicked);
        g_signal_connect_data(back, Utf8Z("clicked"), Marshal.GetFunctionPointerForDelegate(backClicked), 0, 0, 0);
        g_signal_connect_data(assistant, Utf8Z("clicked"), Marshal.GetFunctionPointerForDelegate(assistantClicked), 0, 0, 0);

        gtk_box_pack_start(bar, back, false, false, 6);
        gtk_box_pack_end(bar, assistant, false, false, 6);

        g_object_ref(view);
        gtk_container_remove(parent, view);
        gtk_widget_set_hexpand(view, true);
        gtk_widget_set_vexpand(view, true);
        gtk_box_pack_start(vbox, bar, false, false, 0);
        gtk_box_pack_start(vbox, view, true, true, 0);
        gtk_container_add(parent, vbox);
        gtk_widget_show_all(vbox);
        gtk_widget_hide(bar);
        g_object_unref(view);

        barBox = bar;
        chromeInstalled = true;
    }

    static void ApplyCss(nint widget)
    {
        if (cssInstalled) return;
        var screen = gtk_widget_get_screen(widget);
        if (screen == 0) return;
        var provider = gtk_css_provider_new();
        if (provider == 0) return;
        const string css = """
            box.nai-bridge-bar { background-color: #17151a; padding: 6px 8px; }
            box.nai-bridge-bar button, button.nai-bridge-bar-button {
                background-image: none;
                background-color: #201e24;
                color: #ff713e;
                border: 1px solid #ff713e;
                border-radius: 8px;
                padding: 6px 10px;
                font-weight: bold;
            }
            box.nai-bridge-bar button:hover, button.nai-bridge-bar-button:hover {
                background-color: #2c2931;
            }
            """;
        gtk_css_provider_load_from_data(provider, Utf8Z(css), -1, 0);
        gtk_style_context_add_provider_for_screen(screen, provider, StylePriorityApplication);
        cssInstalled = true;
    }

    static string? CurrentUri(nint view)
    {
        if (view == 0) return null;
        return ReadUtf8(webkit_web_view_get_uri(view));
    }

    internal static bool IsNovelAiUri(string? href)
    {
        if (string.IsNullOrWhiteSpace(href)) return false;
        href = href.Trim().Trim('"');
        return Uri.TryCreate(href, UriKind.Absolute, out var uri)
            && (uri.Scheme == "https" || uri.Scheme == "http")
            && (uri.Host == "novelai.net" || uri.Host.EndsWith(".novelai.net"));
    }

    internal static async Task<string?> Evaluate(PhotinoWindow window, string javascript, int timeoutMs = 20000)
    {
        host = window;
        var tcs = new TaskCompletionSource<string?>(TaskCreationOptions.RunContinuationsAsynchronously);
        GAsyncReadyCallback cb = (source, result, _) =>
        {
            try
            {
                var jsResult = webkit_web_view_run_javascript_finish(source, result, out var error);
                if (error != 0)
                {
                    string msg = "Erreur JavaScript";
                    try
                    {
                        var err = Marshal.PtrToStructure<GError>(error);
                        if (err.Message != 0) msg = Marshal.PtrToStringUTF8(err.Message) ?? msg;
                    }
                    catch { }
                    g_error_free(error);
                    tcs.TrySetException(new InvalidOperationException(msg));
                    return;
                }
                if (jsResult == 0)
                {
                    tcs.TrySetResult(null);
                    return;
                }
                try
                {
                    var value = webkit_javascript_result_get_js_value(jsResult);
                    tcs.TrySetResult(ReadJsValue(value));
                }
                finally
                {
                    webkit_javascript_result_unref(jsResult);
                }
            }
            catch (Exception ex)
            {
                tcs.TrySetException(ex);
            }
        };
        var gch = GCHandle.Alloc(cb);
        try
        {
            OnUi(window, () =>
            {
                var view = FindWebView();
                if (view == 0)
                {
                    tcs.TrySetException(new InvalidOperationException("WebView NovelAI introuvable."));
                    return;
                }
                webkit_web_view_run_javascript(view, Utf8Z(javascript), 0, cb, 0);
            });
            using var cts = new CancellationTokenSource(timeoutMs);
            await using (cts.Token.Register(() => tcs.TrySetException(new TimeoutException("Délai JavaScript dépassé."))))
                return await tcs.Task.ConfigureAwait(false);
        }
        finally
        {
            _ = tcs.Task.ContinueWith(_ => { if (gch.IsAllocated) gch.Free(); });
        }
    }

    internal static async Task<T?> EvaluateJson<T>(PhotinoWindow window, string javascript, int timeoutMs = 20000)
    {
        var wrapped = "(function(){try{return JSON.stringify((function(){" + javascript + "\n})());}catch(e){return JSON.stringify({__naiError:String(e)});}})()";
        var raw = await Evaluate(window, wrapped, timeoutMs);
        if (string.IsNullOrWhiteSpace(raw) || raw == "null") return default;
        using var doc = JsonDocument.Parse(raw);
        if (doc.RootElement.ValueKind == JsonValueKind.Object && doc.RootElement.TryGetProperty("__naiError", out var err))
            throw new InvalidOperationException(err.GetString() ?? "Erreur JavaScript");
        return JsonSerializer.Deserialize<T>(raw);
    }

    static string? ReadJsValue(nint value)
    {
        if (value == 0) return null;
        if (jsc_value_is_string(value))
        {
            var ptr = jsc_value_to_string(value);
            try { return ptr == 0 ? null : Marshal.PtrToStringUTF8(ptr); }
            finally { if (ptr != 0) g_free(ptr); }
        }
        if (jsc_value_is_boolean(value)) return jsc_value_to_boolean(value) ? "true" : "false";
        if (jsc_value_is_number(value)) return jsc_value_to_double(value).ToString(System.Globalization.CultureInfo.InvariantCulture);
        var any = jsc_value_to_string(value);
        try { return any == 0 ? null : Marshal.PtrToStringUTF8(any); }
        finally { if (any != 0) g_free(any); }
    }

    static string? ReadUtf8(nint ptr) => ptr == 0 ? null : Marshal.PtrToStringUTF8(ptr);

    static byte[] Utf8Z(string s)
    {
        var bytes = Encoding.UTF8.GetBytes(s);
        var raw = new byte[bytes.Length + 1];
        Buffer.BlockCopy(bytes, 0, raw, 0, bytes.Length);
        return raw;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct GError
    {
        public uint Domain;
        public int Code;
        public nint Message;
    }
}

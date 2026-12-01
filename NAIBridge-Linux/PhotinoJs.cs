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

    const int InjectTopFrame = 1;
    const int InjectAtDocumentStart = 0;

    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    delegate void GAsyncReadyCallback(nint source, nint result, nint data);

    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_container_get_type();
    [DllImport(Gtk, CallingConvention = CallingConvention.Cdecl)]
    static extern nint gtk_container_get_children(nint container);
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
    [DllImport(GObject, CallingConvention = CallingConvention.Cdecl)]
    static extern bool g_type_check_instance_is_a(nint instance, nint type);
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern nint webkit_web_view_get_type();
    [DllImport(WebKit, CallingConvention = CallingConvention.Cdecl)]
    static extern nint webkit_web_view_get_user_content_manager(nint view);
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

    internal static nint FindWebView(PhotinoWindow window)
    {
        var handle = window.WindowHandle;
        if (handle == 0) return 0;
        return FindWebView(handle, webkit_web_view_get_type());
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

    internal static bool InjectUserScript(PhotinoWindow window, string javascript)
    {
        var view = FindWebView(window);
        if (view == 0) return false;
        var manager = webkit_web_view_get_user_content_manager(view);
        if (manager == 0) return false;
        var source = Utf8Z(javascript);
        var script = webkit_user_script_new(source, InjectTopFrame, InjectAtDocumentStart, 0, 0);
        if (script == 0) return false;
        webkit_user_content_manager_add_script(manager, script);
        webkit_user_script_unref(script);
        return true;
    }

    internal static async Task<string?> Evaluate(PhotinoWindow window, string javascript, int timeoutMs = 20000)
    {
        var view = FindWebView(window);
        if (view == 0) throw new InvalidOperationException("WebView NovelAI introuvable.");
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
            webkit_web_view_run_javascript(view, Utf8Z(javascript), 0, cb, 0);
            using var cts = new CancellationTokenSource(timeoutMs);
            await using (cts.Token.Register(() => tcs.TrySetException(new TimeoutException("Délai JavaScript dépassé."))))
                return await tcs.Task.ConfigureAwait(false);
        }
        finally
        {
            // Keep the callback alive until the task completes, then free it.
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

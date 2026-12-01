using Photino.NET;

namespace NAIBridge.Linux;

static class Program
{
    [STAThread]
    static void Main()
    {
        var window = new PhotinoWindow()
            .SetTitle("NAI Bridge — Linux")
            .SetSize(1280, 840)
            .Center()
            .SetUseOsDefaultLocation(false)
            .Load("https://novelai.net/");
        window.WaitForClose();
    }
}

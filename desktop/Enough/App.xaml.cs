using System.IO;
using System.Windows;
using Microsoft.Win32;
using Forms = System.Windows.Forms;

namespace Enough;

public static class Log
{
    static readonly Lock gate = new();
    public static string Dir = "";
    public static void Write(Exception e)
    {
        lock (gate)
            try
            {
                var f = Path.Combine(Dir, "errors.log");
                if (File.Exists(f) && new FileInfo(f).Length > 500_000) File.Delete(f);
                File.AppendAllText(f, $"{DateTime.Now:s} {e}\n\n");
            }
            catch (IOException) { }
    }
}

public partial class App : Application
{
    public Store Store = null!;
    public Guard Guard = null!;
    public Link Link = null!;
    Forms.NotifyIcon? tray;
    MainWindow? window;
    Mutex? single;

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        var i = Array.IndexOf(e.Args, "--data"); // Tests use their own folder.
        var dir = i >= 0 && i + 1 < e.Args.Length ? Path.GetFullPath(e.Args[i + 1])
            : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Enough");
        var key = "Enough-" + Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(dir.ToLowerInvariant())))[..12];
        single = new Mutex(true, key, out var first);
        var show = new EventWaitHandle(false, EventResetMode.AutoReset, key + "-show");
        if (!first) { show.Set(); Shutdown(); return; }

        Log.Dir = dir;
        DispatcherUnhandledException += (_, x) => { Log.Write(x.Exception); x.Handled = true; };
        Store = new Store(dir);
        Guard = new Guard(Store, Dispatcher);
        ThreadPool.RegisterWaitForSingleObject(show, (_, _) => Dispatcher.BeginInvoke(Open), null, -1, false);

        var menu = new Forms.ContextMenuStrip();
        menu.Items.Add("Open Enough", null, (_, _) => Open());
        menu.Items.Add("Quit (limits stop)", null, (_, _) => Shutdown());
        tray = new Forms.NotifyIcon { Icon = System.Drawing.Icon.ExtractAssociatedIcon(Environment.ProcessPath!), Text = "Enough", Visible = true, ContextMenuStrip = menu };
        tray.MouseClick += (_, m) => { if (m.Button == Forms.MouseButtons.Left) Open(); };

        Guard.Start();
        Link = new Link(Store);
        Guard.Opening += Link.Hurry;
        Link.Start();
        if (!e.Args.Contains("--background") || !Store.Use(s => s.SetUp)) Open();
    }

    void Open()
    {
        if (window == null) { window = new MainWindow(this); window.Closed += (_, _) => window = null; }
        window.Show();
        if (window.WindowState == WindowState.Minimized) window.WindowState = WindowState.Normal;
        window.Activate();
    }

    protected override void OnExit(ExitEventArgs e)
    {
        if (tray != null) { tray.Visible = false; tray.Dispose(); }
        Store?.Save();
        base.OnExit(e);
    }

    const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    public static bool StartsWithWindows
    {
        get { using var k = Registry.CurrentUser.OpenSubKey(RunKey); return k?.GetValue("Enough") != null; }
        set
        {
            using var k = Registry.CurrentUser.CreateSubKey(RunKey);
            if (value) k.SetValue("Enough", $"\"{Environment.ProcessPath}\" --background");
            else k.DeleteValue("Enough", false);
        }
    }
}

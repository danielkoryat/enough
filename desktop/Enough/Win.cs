using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Windows.Automation;

namespace Enough;

[StructLayout(LayoutKind.Sequential)]
public struct Rect { public int L, T, R, B; }

/// <summary>The Windows calls the guard needs.</summary>
public static class Win
{
    [DllImport("user32.dll")] static extern nint GetForegroundWindow();
    [DllImport("user32.dll")] static extern nint GetAncestor(nint h, uint flags);
    [DllImport("user32.dll")] public static extern bool IsWindow(nint h);
    [DllImport("user32.dll")] public static extern bool IsWindowVisible(nint h);
    [DllImport("user32.dll")] public static extern bool IsIconic(nint h);
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(nint h, out uint pid);
    [DllImport("user32.dll")] static extern nint GetWindow(nint h, uint cmd);
    [DllImport("user32.dll")] static extern bool SetWindowPos(nint h, nint after, int x, int y, int w, int hgt, uint flags);
    [DllImport("user32.dll", EntryPoint = "GetWindowLongPtrW")] static extern nint GetLong(nint h, int i);
    [DllImport("user32.dll", EntryPoint = "SetWindowLongPtrW")] static extern nint SetLong(nint h, int i, nint v);
    [DllImport("user32.dll")] static extern bool SetForegroundWindow(nint h);
    [DllImport("user32.dll")] static extern bool ShowWindow(nint h, int cmd);
    [DllImport("user32.dll")] public static extern uint GetDpiForWindow(nint h);
    [DllImport("user32.dll")] static extern bool GetLastInputInfo(ref LastInput i);
    [DllImport("user32.dll")] static extern void keybd_event(byte key, byte scan, uint flags, nuint extra);
    [DllImport("user32.dll")] static extern bool EnumChildWindows(nint h, EnumProc f, nint l);
    [DllImport("dwmapi.dll")] static extern int DwmGetWindowAttribute(nint h, int attr, out Rect r, int size);
    [DllImport("dwmapi.dll")] static extern int DwmGetWindowAttribute(nint h, int attr, out int v, int size);
    delegate bool EnumProc(nint h, nint l);
    [StructLayout(LayoutKind.Sequential)] struct LastInput { public uint Size, Time; }

    /// <summary>The main window in front. Menus and popups belong to their main window.</summary>
    public static nint Foreground()
    {
        var h = GetAncestor(GetForegroundWindow(), 2);
        // Some apps hang their main window on a hidden one, so follow visible owners only.
        while (h != 0 && GetWindow(h, 4) is var owner && owner != 0 && IsWindowVisible(owner)) h = owner;
        return h;
    }

    static readonly Dictionary<uint, (string Name, long At)> names = [];

    /// <summary>Program name in lower case, without ".exe".</summary>
    public static string Program(nint h)
    {
        GetWindowThreadProcessId(h, out var pid);
        var name = NameOf(pid);
        if (name != "applicationframehost") return name;
        // Older Store apps live in a frame that belongs to Windows. The app is the child from another program.
        EnumChildWindows(h, (c, _) =>
        {
            GetWindowThreadProcessId(c, out var p);
            if (p == pid) return true;
            name = NameOf(p);
            return false;
        }, 0);
        return name;
    }

    static string NameOf(uint pid)
    {
        lock (names)
        {
            var now = Environment.TickCount64;
            if (names.TryGetValue(pid, out var n) && now - n.At < 5000) return n.Name; // Process ids get reused.
            if (names.Count > 500) names.Clear();
            string name;
            try { using var p = Process.GetProcessById((int)pid); name = p.ProcessName.ToLowerInvariant(); }
            catch (Exception e) when (e is ArgumentException or InvalidOperationException) { name = ""; }
            names[pid] = (name, now);
            return name;
        }
    }

    public static long IdleMs()
    {
        var i = new LastInput { Size = 8 };
        return GetLastInputInfo(ref i) ? unchecked((uint)Environment.TickCount - i.Time) : 0;
    }

    /// <summary>The window as it looks on screen, without the invisible resize border.</summary>
    public static Rect Bounds(nint h) { DwmGetWindowAttribute(h, 9, out Rect r, 16); return r; }

    /// <summary>True for windows on another virtual desktop and suspended Store apps.</summary>
    public static bool Cloaked(nint h) => DwmGetWindowAttribute(h, 14, out int v, 4) == 0 && v != 0;

    /// <summary>A cover never takes focus, so the window under it stays the one in front.</summary>
    public static void MakeCover(nint h) => SetLong(h, -20, GetLong(h, -20) | 0x08000000 | 0x80);

    /// <summary>Puts the cover directly above its window, so other windows can still go on top.</summary>
    public static void Place(nint cover, nint target, Rect r)
    {
        const uint noActivate = 0x10, noOrder = 0x4, showNow = 0x40;
        var above = GetWindow(target, 3);
        var inPlace = above == cover;
        var after = above != 0 && (GetLong(above, -20) & 8) != 0 ? 0 : above; // Never join the always-on-top windows.
        SetWindowPos(cover, after, r.L, r.T, Math.Max(1, r.R - r.L), Math.Max(1, r.B - r.T), noActivate | showNow | (inPlace ? noOrder : 0));
    }

    /// <summary>Moves a small window to the middle of <paramref name="r"/>, at height <paramref name="y"/>, above everything.</summary>
    public static void MoveTopCenter(nint h, Rect r, int y)
    {
        var w = Bounds(h);
        SetWindowPos(h, -1, (r.L + r.R - (w.R - w.L)) / 2, y, 0, 0, 0x10 | 0x1); // no focus, keep size
    }

    public static bool BringToFront(nint h) { SetForegroundWindow(h); for (var i = 0; i < 10 && Foreground() != h; i++) Thread.Sleep(20); return Foreground() == h; }
    public static void Minimize(nint h) => ShowWindow(h, 6);

    /// <summary>Closes the current browser tab, like pressing Ctrl+W.</summary>
    public static void CloseTab()
    {
        keybd_event(0x11, 0, 0, 0); keybd_event(0x57, 0, 0, 0);
        keybd_event(0x57, 0, 2, 0); keybd_event(0x11, 0, 2, 0);
    }
}

/// <summary>Reads the address of the open tab. Used from the guard thread only, because a busy browser answers slowly.</summary>
public class AddressReader
{
    class Seen { public AutomationElement? Bar; public string? Url; public string Title = ""; public long SearchedAt = -10_000; public int Bottom; }
    readonly Dictionary<nint, Seen> seen = [];

    static readonly Condition bar = new OrCondition(
        new PropertyCondition(AutomationElement.ClassNameProperty, "OmniboxViewViews"),       // Chrome, Edge
        new PropertyCondition(AutomationElement.ClassNameProperty, "BraveOmniboxViewViews"),
        new PropertyCondition(AutomationElement.AutomationIdProperty, "urlbar-input"));       // Firefox
    static readonly Condition page = new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.Document);

    /// <summary>The address, and the bottom of the address bar on screen (0 when there is none).</summary>
    public (string? Url, int Bottom) Read(nint h)
    {
        foreach (var gone in seen.Keys.Where(k => !Win.IsWindow(k)).ToList()) seen.Remove(gone);
        if (!seen.TryGetValue(h, out var s)) seen[h] = s = new();
        try
        {
            var root = AutomationElement.FromHandle(h);
            if (s.Bar == null && Environment.TickCount64 - s.SearchedAt > 1000)
            {
                s.SearchedAt = Environment.TickCount64;
                s.Bar = root.FindFirst(TreeScope.Descendants, bar);
                // A website installed as an app has no address bar, but its page knows its address.
                if (s.Bar == null && root.FindFirst(TreeScope.Descendants, page) is { } doc && Value(doc) is { Length: > 0 } v) s.Url = v;
            }
            if (s.Bar == null) return (s.Url, 0);
            var text = Value(s.Bar);
            var title = root.Current.Name;
            // While someone types in the bar its text is not the open page. A new tab is empty and has a new title.
            if (!s.Bar.Current.HasKeyboardFocus) s.Url = text;
            else if (string.IsNullOrEmpty(text) && title != s.Title) s.Url = null;
            else if (s.Url == null && title != s.Title) s.Url = text; // The page opened and the bar kept the focus.
            s.Title = title;
            var r = s.Bar.Current.BoundingRectangle;
            s.Bottom = r.IsEmpty || s.Bar.Current.IsOffscreen ? 0 : (int)r.Bottom;
            return (s.Url, s.Bottom);
        }
        catch (Exception e) when (e is ElementNotAvailableException or COMException or InvalidOperationException or TimeoutException or ArgumentException)
        {
            s.Bar = null;
            return (s.Url, 0);
        }
    }

    static string? Value(AutomationElement e) => e.TryGetCurrentPattern(ValuePattern.Pattern, out var p) ? ((ValuePattern)p).Current.Value : null;
}

using System.Windows;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Threading;

namespace Enough;

/// <summary>The pause or block screen that lies over one window. A browser's tabs and address bar stay usable.</summary>
public class Cover : Window
{
    static readonly Brush back = Paint("#102A23"), ink = Paint("#FFFFFF"), soft = Paint("#A9C4BA"), mint = Paint("#80DEBF"), dark = Paint("#06251C"), raised = Paint("#1F4A3D");
    static Brush Paint(string c) { var b = (Brush)new BrushConverter().ConvertFromString(c)!; b.Freeze(); return b; }

    public event Action? Leave, Go;
    public event Action<int>? Need;

    readonly nint target;
    readonly DispatcherTimer follow = new() { Interval = TimeSpan.FromMilliseconds(60) };
    readonly DispatcherTimer second = new() { Interval = TimeSpan.FromSeconds(1) };
    int fromTop;

    public Cover(nint target, bool site, Group g, string label, Verdict v, DayStat stat, bool weekend, bool canNeed, Func<Seen> seen)
    {
        this.target = target;
        WindowStyle = WindowStyle.None; ResizeMode = ResizeMode.NoResize; ShowInTaskbar = false; ShowActivated = false;
        Title = "Enough cover"; Background = back; ThemeMode = ThemeMode.None;
        WindowStartupLocation = WindowStartupLocation.Manual; Left = Top = -32000; Width = Height = 10;

        var close = site ? "Close this tab" : $"Minimise {label}";
        var panel = new StackPanel { Width = 460, Margin = new(24) };
        Content = new Viewbox { Child = panel, StretchDirection = StretchDirection.DownOnly };
        if (v is Verdict.Pause p)
        {
            var limit = g.LimitFor(weekend);
            panel.Children.Add(Line("What did you come for?", 30, ink, true));
            panel.Children.Add(Facts(g, seen));
            // Each device has its own limit.
            if (limit > 0) panel.Children.Add(Line($"{Text.Time(Math.Max(0, limit * Engine.Min - stat.UsedMs))} left for {g.Name}{(seen().OtherAt == null ? "" : " on this PC")}", 16, soft));
            panel.Children.Add(Press("Not now", true, () => Leave?.Invoke()));
            var go = Press("", false, () => Go?.Invoke());
            panel.Children.Add(go);
            CountDown(go, p.Seconds, n => $"Open {label} in {n}", $"Open {label}");
        }
        else if (v is Verdict.Blocked b)
        {
            panel.Children.Add(Line(b.Reason switch
            {
                Reason.Always => $"{label} is always blocked",
                Reason.Focus => "Focus time",
                Reason.Quiet => "Quiet hours",
                Reason.Daily => "That's it for today",
                _ => "Time for a break",
            }, 30, ink, true));
            var until = DateTimeOffset.FromUnixTimeMilliseconds(b.Until).LocalDateTime;
            var clock = Line("", 56, mint);
            void Show() => clock.Text = TimeSpan.FromMilliseconds(Math.Max(0, b.Until - Store.Now)) is var s && s.TotalHours >= 1 ? "" : $"{(int)s.TotalMinutes}:{s.Seconds:00}";
            if (b.Reason is Reason.Break or Reason.Focus) { Show(); second.Tick += (_, _) => Show(); panel.Children.Add(clock); }
            panel.Children.Add(Line(b.Reason switch
            {
                Reason.Always => $"You chose this for {g.Name}.",
                Reason.Break => $"You used {g.Name} for {(g.StraightMin == 1 ? "a minute" : $"{g.StraightMin} minutes")} straight.",
                Reason.Daily => $"You used the {Text.Time(g.LimitFor(weekend) * Engine.Min)} you set for {g.Name}. It opens again at {until:HH:mm}.",
                _ => $"{g.Name} opens again at {until:HH:mm}.",
            }, 16, soft));
            panel.Children.Add(Facts(g, seen));
            panel.Children.Add(Press(close, true, () => Leave?.Invoke()));
            if (canNeed)
            {
                var ask = Line($"I need {label} for", 16, ink); ask.Margin = new(0, 22, 0, 4);
                panel.Children.Add(ask);
                var row = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center };
                foreach (var m in Engine.NeedMin)
                {
                    var b2 = Press($"{m} min", false, () => Need?.Invoke(m), shape: true);
                    b2.Width = 120; b2.Margin = new(5, 6, 5, 6);
                    row.Children.Add(b2);
                }
                panel.Children.Add(row);
                row.Margin = new(0, 0, 0, 8);
                panel.Children.Add(Line($"Only {label} opens." + (stat.NeededMs >= Engine.Min ? $" {Text.Time(stat.NeededMs)} so far today." : ""), 13, soft));
            }
            // A focus session is ended from the main window, and an always-blocked group has no time to extend.
            else if (b.Reason is not (Reason.Always or Reason.Focus) && Engine.CanExtend(g, stat))
            {
                Button more = null!;
                var asked = false;
                more = Press("I need 5 more minutes", false, () =>
                {
                    if (asked) { Go?.Invoke(); return; }
                    asked = true;
                    CountDown(more, 30, n => $"Open for 5 minutes in {n}", "Open for 5 minutes");
                });
                panel.Children.Add(more);
                if (g.Strictness == Strictness.Firm) panel.Children.Add(Line("Once a day", 13, soft));
            }
        }

        SourceInitialized += (_, _) => Win.MakeCover(Handle);
        follow.Tick += (_, _) => Place();
        Closed += (_, _) => { follow.Stop(); second.Stop(); };
        second.Start();
    }

    nint Handle => new WindowInteropHelper(this).Handle;

    /// <summary>Moves with the window. <paramref name="barBottom"/> is the bottom of the address bar on screen, or 0.</summary>
    public void Follow(int barBottom)
    {
        var r = Win.Bounds(target);
        var dpi = Win.GetDpiForWindow(target) / 96.0;
        fromTop = barBottom > r.T ? barBottom - r.T + (int)(8 * dpi) : (int)(32 * dpi);
        if (IsLoaded) return;
        new WindowInteropHelper(this).EnsureHandle();
        Place();
        Show();
        Place();
        follow.Start();
    }

    void Place()
    {
        if (!Win.IsWindow(target) || Win.IsIconic(target)) return; // The guard closes this cover in a moment.
        var r = Win.Bounds(target);
        r.T += fromTop;
        Win.Place(Handle, target, r);
    }

    void CountDown(Button b, int from, Func<int, string> wait, string ready)
    {
        var n = from;
        b.IsEnabled = false; b.Content = wait(n);
        EventHandler tick = null!;
        tick = (_, _) =>
        {
            if (--n > 0) { b.Content = wait(n); return; }
            second.Tick -= tick;
            b.Content = ready; b.IsEnabled = true;
        };
        second.Tick += tick;
    }

    /// <summary>Today's opens and time for this app, and the time of its whole group. Follows new numbers from the phone while it is shown.</summary>
    StackPanel Facts(Group g, Func<Seen> seen)
    {
        var rows = new StackPanel();
        var note = Line("", 13, soft);
        var values = new List<TextBlock>();
        foreach (var what in new[] { $"{seen().Name} opened", $"Time on {seen().Name}", $"Time on all {g.Name}" })
        {
            var (name, value) = (Line(what, 16, soft), Line("", 16, ink, true));
            name.TextAlignment = TextAlignment.Left; name.Margin = value.Margin = new(0, 4, 0, 4);
            var row = new DockPanel();
            DockPanel.SetDock(value, Dock.Right);
            row.Children.Add(value); row.Children.Add(name);
            values.Add(value); rows.Children.Add(row);
        }
        void Fill()
        {
            var x = seen();
            (values[0].Text, values[1].Text, values[2].Text) = (x.Opened, Text.Time(x.Ms), Text.Time(x.GroupMs));
            note.Text = x.OtherAt is not { } at ? "Today" : "Today, phone and PC together" + (Store.Now - at > 10 * Engine.Min ? $". Phone heard {Text.Ago(at)}" : "");
        }
        Fill();
        second.Tick += (_, _) => Fill();
        var all = new StackPanel { Margin = new(0, 8, 0, 0) };
        all.Children.Add(new Border { Child = rows, Background = raised, CornerRadius = new(14), Padding = new(18, 8, 18, 8), Margin = new(0, 0, 0, 8) });
        all.Children.Add(note);
        return all;
    }

    static TextBlock Line(string text, double size, Brush color, bool bold = false) => new()
    {
        Text = text, FontSize = size, Foreground = color, FontFamily = new("Segoe UI Variable Display, Segoe UI"),
        FontWeight = bold ? FontWeights.SemiBold : FontWeights.Normal,
        TextAlignment = TextAlignment.Center, TextWrapping = TextWrapping.Wrap, Margin = new(0, 0, 0, 10),
    };

    static Button Press(string text, bool main, Action act, bool shape = false)
    {
        // Drawn here, so the cover looks the same in every Windows theme.
        var face = new FrameworkElementFactory(typeof(Border));
        face.SetValue(Border.CornerRadiusProperty, new CornerRadius(24));
        face.SetValue(Border.BackgroundProperty, main ? mint : shape ? raised : Brushes.Transparent);
        var words = new FrameworkElementFactory(typeof(ContentPresenter));
        words.SetValue(HorizontalAlignmentProperty, HorizontalAlignment.Center);
        words.SetValue(VerticalAlignmentProperty, VerticalAlignment.Center);
        face.AppendChild(words);
        var template = new ControlTemplate(typeof(Button)) { VisualTree = face };
        var off = new Trigger { Property = IsEnabledProperty, Value = false };
        off.Setters.Add(new Setter(OpacityProperty, 0.65));
        template.Triggers.Add(off);
        var b = new Button
        {
            Content = text, Template = template, Height = 48, HorizontalAlignment = HorizontalAlignment.Stretch, FontSize = 16, FontWeight = FontWeights.SemiBold, Cursor = System.Windows.Input.Cursors.Hand,
            Foreground = main ? dark : ink, Margin = new(0, main ? 20 : 6, 0, 0), FontFamily = new("Segoe UI Variable Text, Segoe UI"),
        };
        b.Click += (_, _) => act();
        return b;
    }
}

/// <summary>A small message at the top of a window. It goes away by itself and never takes focus.</summary>
public class Notice : Window
{
    Notice(string text)
    {
        WindowStyle = WindowStyle.None; ResizeMode = ResizeMode.NoResize; ShowInTaskbar = false; ShowActivated = false; Topmost = true;
        AllowsTransparency = true; Background = Brushes.Transparent; ThemeMode = ThemeMode.None; Title = "Enough notice";
        SizeToContent = SizeToContent.WidthAndHeight; IsHitTestVisible = false; Left = Top = -32000;
        Content = new Border
        {
            Background = new SolidColorBrush(Color.FromRgb(0x10, 0x2A, 0x23)), CornerRadius = new(22), Padding = new(24, 11, 24, 12),
            Child = new TextBlock { Text = text, Foreground = Brushes.White, FontSize = 17, FontWeight = FontWeights.SemiBold, FontFamily = new("Segoe UI Variable Text, Segoe UI") },
        };
    }

    public static void Over(nint target, int barBottom, string text)
    {
        var n = new Notice(text);
        var h = new WindowInteropHelper(n).EnsureHandle();
        Win.MakeCover(h);
        n.Show();
        var r = Win.Bounds(target);
        var dpi = Win.GetDpiForWindow(target) / 96.0;
        Win.MoveTopCenter(h, r, (barBottom > r.T ? barBottom : r.T + (int)(32 * dpi)) + (int)(20 * dpi));
        var t = new DispatcherTimer { Interval = TimeSpan.FromSeconds(6) };
        t.Tick += (_, _) => { t.Stop(); n.Close(); };
        t.Start();
    }
}

public static class Text
{
    public static string Time(long ms)
    {
        var m = Math.Max(0, ms) / Engine.Min;
        return m == 0 && ms > 0 ? "under 1 min" : m < 60 ? $"{m} min" : m % 60 == 0 ? $"{m / 60} h" : $"{m / 60} h {m % 60} min";
    }
    public static string Ago(long at)
    {
        var ms = Store.Now - at;
        return ms < 2 * Engine.Min ? "just now" : ms < 1440 * Engine.Min ? $"{Time(ms)} ago" : $"{ms / (1440 * Engine.Min)} d ago";
    }
    public static string Times(int n) => n == 1 ? "once" : n == 2 ? "twice" : $"{n} times";
}

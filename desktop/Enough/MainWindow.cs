using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Threading;

namespace Enough;

/// <summary>Small pieces shared by the main window and the group editor.</summary>
static class Ui
{
    public static readonly Brush Green = new SolidColorBrush(Color.FromRgb(0x2B, 0xA0, 0x7E));

    public static TextBlock Words(string text, double size = 14, bool bold = false, bool soft = false)
    {
        var t = new TextBlock { Text = text, FontSize = size, FontWeight = bold ? FontWeights.SemiBold : FontWeights.Normal, TextWrapping = TextWrapping.Wrap, VerticalAlignment = VerticalAlignment.Center };
        t.SetResourceReference(TextBlock.ForegroundProperty, soft ? "TextFillColorSecondaryBrush" : "TextFillColorPrimaryBrush");
        return t;
    }

    public static Border Card(params UIElement[] parts)
    {
        var p = new StackPanel();
        foreach (var x in parts) p.Children.Add(x);
        var b = new Border { Child = p, CornerRadius = new(10), Padding = new(20, 16, 20, 16), Margin = new(0, 0, 0, 12), BorderThickness = new(1) };
        b.SetResourceReference(Border.BackgroundProperty, "CardBackgroundFillColorDefaultBrush");
        b.SetResourceReference(Border.BorderBrushProperty, "CardStrokeColorDefaultBrush");
        return b;
    }

    /// <summary>Words on the left, a control on the right.</summary>
    public static DockPanel Row(UIElement left, UIElement right)
    {
        var d = new DockPanel { Margin = new(0, 4, 0, 4) };
        DockPanel.SetDock(right, Dock.Right);
        d.Children.Add(right); d.Children.Add(left);
        return d;
    }

    public static Button Push(string text, Action act, bool main = false)
    {
        var b = new Button { Content = text, Padding = new(14, 7, 14, 7), Margin = new(0, 0, 8, 0), VerticalAlignment = VerticalAlignment.Center };
        if (main) b.SetResourceReference(FrameworkElement.StyleProperty, "AccentButtonStyle");
        b.Click += (_, _) => act();
        return b;
    }

    public static T Gap<T>(T e, double top = 0, double bottom = 0) where T : FrameworkElement { e.Margin = new(e.Margin.Left, top, e.Margin.Right, bottom); return e; }
}

public class MainWindow : Window
{
    readonly App app;
    readonly StackPanel body = new() { MaxWidth = 720, Margin = new(28, 20, 28, 20) };
    readonly DispatcherTimer timer = new() { Interval = TimeSpan.FromSeconds(1) };
    long endAskedAt;
    string lastLook = "";

    public MainWindow(App app)
    {
        this.app = app;
        Title = "Enough"; Width = 760; Height = 780; MinWidth = 480; MinHeight = 400;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        Content = new ScrollViewer { Content = body, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        timer.Tick += (_, _) => { if (app.Store.Use(s => s.SetUp)) Today(); };
        Closed += (_, _) => timer.Stop();
        if (app.Store.Use(s => s.SetUp)) Today(); else Welcome();
        timer.Start();
    }

    void Welcome()
    {
        body.Children.Clear();
        body.Children.Add(Ui.Gap(Ui.Words("Enough", 30, true), 0, 4));
        body.Children.Add(Ui.Gap(Ui.Words("Limits the apps and websites that take your time on this PC.", 15, soft: true), 0, 16));

        var picks = Catalog.Services.Select(k => (k, box: new CheckBox { Content = k.Name, Width = 150, IsChecked = k.Name is "Facebook" or "Instagram" or "LinkedIn" or "X" or "TikTok" or "YouTube" })).ToList();
        var wrap = new WrapPanel();
        foreach (var p in picks) wrap.Children.Add(p.box);
        body.Children.Add(Ui.Card(Ui.Gap(Ui.Words("What do you want to limit?", 17, true), 0, 8), wrap,
            Ui.Gap(Ui.Words("The website and the app count together. You can add any other site or app later.", soft: true), 8)));

        var social = new Stepper(15, 5, 240, 5, "min"); var video = new Stepper(30, 5, 240, 5, "min");
        body.Children.Add(Ui.Card(Ui.Gap(Ui.Words("Time per day", 17, true), 0, 8),
            Ui.Row(Ui.Words("Social"), social), Ui.Row(Ui.Words("Video"), video),
            Ui.Gap(Ui.Words("After 10 minutes straight, each group is blocked for 10 minutes.", soft: true), 8)));

        body.Children.Add(Ui.Card(Ui.Gap(Ui.Words("What Enough sees", 17, true), 0, 8),
            Ui.Words("To know what is open, it reads the name of the app in front and the address in Chrome, Edge, Brave or Firefox. It keeps only the time used for things you limit, in one file on this PC. It never goes online.", soft: true)));

        var start = new CheckBox { Content = "Start with Windows, so the limits always work", IsChecked = true };
        body.Children.Add(Ui.Gap(start, 4, 12));
        body.Children.Add(Ui.Push("Start", () =>
        {
            Group Make(string id, string name, bool isVideo, int min)
            {
                var mine = picks.Where(p => p.box.IsChecked == true && p.k.Video == isVideo).Select(p => p.k).ToList();
                return new() { Id = id, Name = name, Apps = [.. mine.SelectMany(k => k.Apps)], Sites = [.. mine.SelectMany(k => k.Sites)], DailyMin = min, WeekendMin = min, CreatedAt = Store.Now };
            }
            app.Store.Change(s =>
            {
                s.Groups = new[] { Make("social", "Social", false, social.Value), Make("video", "Video", true, video.Value) }.Where(g => g.Sites.Count > 0).ToList();
                s.SetUp = true;
            });
            App.StartsWithWindows = start.IsChecked == true;
            app.Guard.Wake();
            Today();
        }, true));
    }

    void Today()
    {
        var now = Store.Now;
        var day = Store.Today;
        var weekend = Store.IsWeekend(day);
        var (groups, pending, focus) = app.Store.Use(s => (
            s.Groups.Select(g => (g, stat: s.Stat(g.Id, day), live: s.LiveOf(g.Id),
                week: Enumerable.Range(day - 6, 7).Select(d => (d, s.Stat(g.Id, d).UsedMs)).ToList())).ToList(),
            s.Pending.ToDictionary(), s.FocusUntil));
        // Redraw only when something visible changed, so a click is never lost.
        var look = string.Join("|", groups.Select(x => $"{x.g.GetHashCode()} {x.stat.UsedMs / Engine.Min} {x.stat.UsedMs > 0} {x.stat.WalkedAway} {Math.Max(0, x.live.BreakUntil - now) / Engine.Min} {x.live.BreakUntil > now}"))
            + $"|{pending.Count}|{day}|{(focus > now ? (focus - now) / 1000 : 0)}|{endAskedAt > 0}";
        if (look == lastLook) return;
        lastLook = look;

        body.Children.Clear();
        var used = groups.Sum(x => x.stat.UsedMs);
        body.Children.Add(Ui.Words(Text.Time(used), 34, true));
        var away = groups.Sum(x => x.stat.WalkedAway);
        body.Children.Add(Ui.Gap(Ui.Words("on limited apps and websites today, on this PC." + (away > 0 ? $" You walked away {Text.Times(away)}." : ""), soft: true), 0, 16));

        if (focus > now)
        {
            var left = TimeSpan.FromMilliseconds(focus - now);
            var wait = endAskedAt > 0 ? 30 - (now - endAskedAt) / 1000 : 0;
            var end = Ui.Push(endAskedAt == 0 ? "End early" : wait > 0 ? $"End in {wait}" : "End now", () =>
            {
                if (endAskedAt == 0) endAskedAt = Store.Now;
                else if (Store.Now - endAskedAt >= 30_000) { endAskedAt = 0; app.Store.Change(s => s.FocusUntil = 0); app.Guard.Wake(); }
                lastLook = ""; Today();
            });
            end.IsEnabled = wait <= 0;
            body.Children.Add(Ui.Card(Ui.Row(Ui.Words($"Everything is blocked for {(int)left.TotalMinutes}:{left.Seconds:00}", 17, true), end)));
        }
        else
        {
            endAskedAt = 0;
            var row = new WrapPanel { Margin = new(0, 10, 0, 0) };
            foreach (var m in new[] { 15, 25, 50, 90 })
                row.Children.Add(Ui.Push($"{m} min", () => { app.Store.Change(s => s.FocusUntil = Store.Now + m * Engine.Min); app.Guard.Wake(); Today(); }));
            body.Children.Add(Ui.Card(Ui.Words("Block everything now", 17, true), row));
        }

        foreach (var x in groups)
        {
            var g = x.g;
            var limit = g.LimitFor(weekend);
            var parts = new List<UIElement> { Ui.Row(Ui.Words(g.Name, 17, true), Ui.Push("Edit", () => Edit(g))) };
            parts.Add(Ui.Gap(Ui.Words(string.Join(", ", g.Sites.Concat(g.Apps).Select(Catalog.Label).Distinct()), soft: true), 0, 10));
            if (g.Always) parts.Add(Ui.Words("Always blocked"));
            else
            {
                if (limit > 0) parts.Add(new ProgressBar { Maximum = limit * Engine.Min, Value = Math.Min(limit * Engine.Min, x.stat.UsedMs), Height = 6, Foreground = Ui.Green, Margin = new(0, 0, 0, 8) });
                parts.Add(Ui.Words(limit > 0 ? $"{Text.Time(x.stat.UsedMs)} of {Text.Time(limit * Engine.Min)}" : $"{Text.Time(x.stat.UsedMs)} today, no daily limit"));
                parts.Add(Ui.Words(x.live.BreakUntil > now ? $"On a break until {DateTimeOffset.FromUnixTimeMilliseconds(x.live.BreakUntil).LocalDateTime:HH:mm}"
                    : g.StraightMin > 0 ? $"Up to {g.StraightMin} min straight, then a {g.BreakMin} min break" : "No straight-use limit", soft: true));
            }
            if (pending.TryGetValue(g.Id, out var p))
                parts.Add(Ui.Gap(Ui.Row(Ui.Words(p.Group == null ? "Will be deleted tomorrow at 04:00" : "Easier rules start tomorrow at 04:00", soft: true),
                    Ui.Push("Keep current rules", () => { app.Store.Change(s => s.Pending.Remove(g.Id)); Today(); })), 8));
            if (x.week.Any(w => w.UsedMs > 0)) parts.Add(Week(x.week));
            body.Children.Add(Ui.Card([.. parts]));
        }

        var add = Ui.Push("Add a group", () => Edit(null));
        var start = new CheckBox { Content = "Start with Windows", IsChecked = App.StartsWithWindows };
        start.Click += (_, _) => App.StartsWithWindows = start.IsChecked == true;
        body.Children.Add(Ui.Row(add, start));
        body.Children.Add(Ui.Gap(Ui.Words("Closing this window keeps the limits on. To stop them, right-click the Enough icon near the clock and choose Quit.", 13, soft: true), 12));
    }

    /// <summary>The last seven days, one bar a day.</summary>
    static Grid Week(List<(int Day, long Ms)> week)
    {
        var grid = new Grid { Margin = new(0, 14, 0, 0) };
        var top = Math.Max(Engine.Min, week.Max(w => w.Ms));
        foreach (var (d, ms) in week)
        {
            var name = DateOnly.FromDayNumber(d).ToString("ddd", System.Globalization.CultureInfo.InvariantCulture);
            var col = new StackPanel { VerticalAlignment = VerticalAlignment.Bottom, ToolTip = $"{name}: {Text.Time(ms)}", Background = Brushes.Transparent };
            col.Children.Add(new Border { Height = ms == 0 ? 0 : Math.Max(3, 48.0 * ms / top), Width = 22, Background = Ui.Green, CornerRadius = new(4, 4, 0, 0) });
            var t = Ui.Words(name, 12, soft: true); t.HorizontalAlignment = HorizontalAlignment.Center;
            col.Children.Add(t);
            Grid.SetColumn(col, grid.ColumnDefinitions.Count);
            grid.ColumnDefinitions.Add(new());
            grid.Children.Add(col);
        }
        return grid;
    }

    void Edit(Group? g)
    {
        var e = new EditWindow(g) { Owner = this };
        if (e.ShowDialog() != true) return;
        var id = g?.Id ?? Guid.NewGuid().ToString("N");
        var later = app.Store.SaveGroup(id, e.Result == null ? null : e.Result with { Id = id });
        app.Guard.Wake();
        lastLook = ""; Today();
        if (later) MessageBox.Show(this, "This makes the rules easier, so it starts tomorrow at 04:00.", "Enough");
    }
}

/// <summary>A number with minus and plus.</summary>
public class Stepper : StackPanel
{
    public int Value { get; private set; }

    public Stepper(int value, int min, int max, int step, string unit, string? zero = null)
    {
        Orientation = Orientation.Horizontal; Value = value;
        var text = Ui.Words("", 14); text.Width = 90; text.TextAlignment = TextAlignment.Center;
        void Show() => text.Text = Value == 0 && zero != null ? zero : unit == ":" ? $"{Value / 60:00}:{Value % 60:00}" : $"{Value} {unit}";
        Button Step(string sign, int by, string name)
        {
            var b = new Button { Content = sign, Width = 34, Height = 32, Padding = new(0) };
            System.Windows.Automation.AutomationProperties.SetName(b, name);
            // Times of day go round the clock; other numbers stop at the ends.
            b.Click += (_, _) => { Value = unit == ":" ? (Value + by + 1440) % 1440 : Math.Clamp(Value + by, min, max); Show(); };
            return b;
        }
        Children.Add(Step("−", -step, "Less")); Children.Add(text); Children.Add(Step("+", step, "More"));
        Show();
    }
}

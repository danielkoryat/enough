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
    bool progress;
    int picked = 6;
    string linkSays = "";
    bool linking, askAddress;

    public MainWindow(App app)
    {
        this.app = app;
        Title = "Enough"; Width = 760; Height = 780; MinWidth = 480; MinHeight = 400;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        Content = new ScrollViewer { Content = body, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        timer.Tick += (_, _) => { if (app.Store.Use(s => s.SetUp)) Draw(); };
        Closed += (_, _) => timer.Stop();
        if (app.Store.Use(s => s.SetUp)) Draw(); else Welcome();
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
            Ui.Words("To know what is open, it reads the name of the app in front and the address in Chrome, Edge, Brave or Firefox. It keeps only the time used for things you limit, in one file on this PC. Nothing goes to the internet.", soft: true)));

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

    void Draw() { if (progress) Progress(); else Today(); }

    /// <summary>Today and Progress, at the top of the window.</summary>
    void Tabs()
    {
        body.Children.Clear();
        var row = new StackPanel { Orientation = Orientation.Horizontal, Margin = new(0, 0, 0, 18) };
        foreach (var (name, on) in new[] { ("Today", !progress), ("Progress", progress) })
        {
            var words = Ui.Words(name, 16, on, soft: !on);
            var tab = new Button
            {
                Content = new Border { Child = words, Padding = new(2, 4, 2, 6), BorderThickness = new(0, 0, 0, 3), BorderBrush = on ? Ui.Green : Brushes.Transparent },
                Background = Brushes.Transparent, BorderThickness = new(0), Padding = new(0), Margin = new(0, 0, 22, 0),
            };
            System.Windows.Automation.AutomationProperties.SetName(tab, name);
            tab.Click += (_, _) => { if (on) return; progress = !progress; lastLook = ""; Draw(); (Content as ScrollViewer)?.ScrollToTop(); };
            row.Children.Add(tab);
        }
        body.Children.Add(row);
    }

    void Today()
    {
        var now = Store.Now;
        var day = Store.Today;
        var weekend = Store.IsWeekend(day);
        var (groups, pending, focus, phone, used) = app.Store.Use(s => (
            s.Groups.Select(g => (g, stat: s.Stat(g.Id, day), live: s.LiveOf(g.Id))).ToList(),
            s.Pending.ToDictionary(), s.FocusUntil, s.Phone?.Day(day).Total ?? 0, Link.Mine(s).Day(day).Total));
        // Redraw only when something visible changed, so a click is never lost.
        var look = string.Join("|", groups.Select(x => $"{x.g.GetHashCode()} {x.stat.UsedMs / Engine.Min} {x.stat.UsedMs > 0} {x.stat.NeededMs / Engine.Min} {x.stat.WalkedAway} {x.stat.OpenBy.Values.Sum()} {string.Join(',', x.stat.By.Values.Select(v => v / Engine.Min))} {Math.Max(0, x.live.BreakUntil - now) / Engine.Min} {x.live.BreakUntil > now}"))
            + $"|{pending.Count}|{day}|{(focus > now ? (focus - now) / 1000 : 0)}|{endAskedAt > 0}|{phone / Engine.Min}";
        if (look == lastLook) return;
        lastLook = look;

        Tabs();
        body.Children.Add(Ui.Words(Text.Time(used + phone), 40, true));
        if (phone > 0) body.Children.Add(Ui.Words($"{Text.Time(used)} on this PC, {Text.Time(phone)} on your phone", 15));
        var away = groups.Sum(x => x.stat.WalkedAway);
        body.Children.Add(Ui.Gap(Ui.Words("on limited apps and websites today" + (phone > 0 ? "." : ", on this PC.") + (away > 0 ? $" You walked away {Text.Times(away)}." : ""), soft: true), 0, 16));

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
                if (limit > 0) parts.Add(Charts.Meter(x.stat.UsedMs / (double)(limit * Engine.Min)));
                parts.Add(Ui.Words(limit > 0 ? $"{Text.Time(x.stat.UsedMs)} of {Text.Time(limit * Engine.Min)}" : $"{Text.Time(x.stat.UsedMs)} today, no daily limit"));
                parts.Add(Ui.Words(x.live.BreakUntil > now ? $"On a break until {DateTimeOffset.FromUnixTimeMilliseconds(x.live.BreakUntil).LocalDateTime:HH:mm}"
                    : g.StraightMin > 0 ? $"Up to {g.StraightMin} min straight, then a {g.BreakMin} min break" : "No straight-use limit", soft: true));
            }
            foreach (var a in Devices.Apps(x.stat))
                parts.Add(Ui.Gap(Ui.Row(Ui.Words(a.Name), Ui.Words(Text.Time(a.Ms) + (a.Opens > 0 ? $", opened {Text.Times(a.Opens)}" : ""), soft: true)), 6));
            if (x.stat.NeededMs >= Engine.Min) parts.Add(Ui.Words($"Plus {Text.Time(x.stat.NeededMs)} opened when needed", soft: true));
            if (pending.TryGetValue(g.Id, out var p))
                parts.Add(Ui.Gap(Ui.Row(Ui.Words(p.Group == null ? "Will be deleted tomorrow at 04:00" : "Easier rules start tomorrow at 04:00", soft: true),
                    Ui.Push("Keep current rules", () => { app.Store.Change(s => s.Pending.Remove(g.Id)); Today(); })), 8));
            body.Children.Add(Ui.Card([.. parts]));
        }

        var add = Ui.Push("Add a group", () => Edit(null));
        var start = new CheckBox { Content = "Start with Windows", IsChecked = App.StartsWithWindows };
        start.Click += (_, _) => App.StartsWithWindows = start.IsChecked == true;
        body.Children.Add(Ui.Row(add, start));
        body.Children.Add(Ui.Gap(Ui.Words("Closing this window keeps the limits on. To stop them, right-click the Enough icon near the clock and choose Quit.", 13, soft: true), 12));
    }

    /// <summary>The last seven days on this PC and the linked phone.</summary>
    void Progress()
    {
        var day = Store.Today;
        var from = day - 6;
        var (pc, phone, linked, groups) = app.Store.Use(s => (Link.Mine(s), s.Phone, s.LinkCode != null,
            s.Groups.Select(g => (g.Name, Week: Enumerable.Range(from, 7).Select(d => s.Stat(g.Id, d)).ToList())).ToList()));
        var both = phone != null;
        var look = $"{day}|{picked}|{linkSays}|{linking}|{askAddress}|{linked}|{pc.Days.Values.Sum(d => d.Total) / Engine.Min}|{pc.Days.Values.Sum(d => d.OpenBy.Values.Sum())}|{phone?.Days.Values.Sum(d => d.OpenBy.Values.Sum())}|{phone?.At / (5 * Engine.Min)}|{phone?.Days.Values.Sum(d => d.Total) / Engine.Min}|{(both ? Text.Ago(phone!.At) : "")}";
        if (look == lastLook) return;
        lastLook = look;
        Tabs();

        var week = Enumerable.Range(from, 7).Select(d => (Day: d, Phone: phone?.Day(d).Total ?? 0, Pc: pc.Day(d).Total)).ToList();
        body.Children.Add(Ui.Words(Text.Time(week.Sum(w => w.Phone + w.Pc)), 40, true));
        body.Children.Add(Ui.Words("on limited apps and websites in the last 7 days" + (both ? ", phone and PC together." : ", on this PC."), 15, soft: true));
        if (Devices.Change(phone == null ? [pc] : [pc, phone], day) is { } x)
        {
            var p = Math.Round(Math.Abs(x) * 100);
            body.Children.Add(Ui.Gap(Ui.Words(p < 5 ? "About the same a day as the week before." : $"{p}% {(x < 0 ? "less" : "more")} a day than the week before.", 15), 4));
        }
        body.Children.Add(new Border { Height = 16 });

        static string Name(int d, string f) => DateOnly.FromDayNumber(d).ToString(f, System.Globalization.CultureInfo.InvariantCulture);
        var w = week[picked];
        var says = (picked == 6 ? "Today" : Name(w.Day, "dddd")) + ": " + (both ? $"{Text.Time(w.Phone)} on the phone, {Text.Time(w.Pc)} on the PC" : Text.Time(w.Pc));
        var chart = Charts.Bars(week.Select(d => new Charts.Bar(Name(d.Day, "ddd"), $"{(d.Phone + d.Pc) / Engine.Min}", d.Phone, d.Pc,
            $"{Name(d.Day, "dddd")}: {Text.Time(d.Phone + d.Pc)}")).ToList(), 130, 34, 10 * Engine.Min, picked, i => { picked = i; Draw(); });
        body.Children.Add(both ? Ui.Card(Ui.Words("Each day, in minutes", 17, true), Charts.Legend(), chart, Ui.Gap(Ui.Words(says, soft: true), 10))
            : Ui.Card(Ui.Words("Each day, in minutes", 17, true), chart, Ui.Gap(Ui.Words(says, soft: true), 10)));

        if (!linked) body.Children.Add(LinkCard());

        var use = Devices.Services(phone, pc, from, day);
        if (use.Count > 0)
            body.Children.Add(Ui.Card([Ui.Words("Where the time goes", 17, true), .. use.Select(u => Charts.Service(u, Math.Max(1, use[0].Total), both))]));

        var found = Devices.Find(phone, pc, day);
        body.Children.Add(Ui.Card([Ui.Words("What stands out", 17, true), .. found.Count == 0
            ? [Ui.Gap(Ui.Words("Nothing clear yet. This fills in after a few days of use.", soft: true), 8)]
            : found.SelectMany(f => new UIElement[] { Ui.Gap(Ui.Words(f.Title, 15, true), 12), Ui.Words(f.Body, soft: true) })]));

        var (a, b) = (Devices.Hours(phone, from, day), Devices.Hours(pc, from, day));
        if (a.Sum() + b.Sum() >= Engine.Min)
        {
            var hours = Enumerable.Range(0, 24).Select(h => new Charts.Bar(h % 6 == 0 ? $"{h:00}:00" : "", "", a[h], b[h], $"{h:00}:00 to {(h + 1) % 24:00}:00: {Text.Time(a[h] + b[h])}")).ToList();
            var top = Enumerable.Range(0, 24).MaxBy(h => a[h] + b[h]);
            body.Children.Add(Ui.Card([Ui.Words("By time of day", 17, true), .. both ? new[] { Charts.Legend() } : [], Charts.Bars(hours, 90, 18, Engine.Min),
                Ui.Gap(Ui.Words($"Total over 7 days. Busiest hour: {top:00}:00, {Text.Time(a[top] + b[top])}.", soft: true), 10)]));
        }

        foreach (var (name, days) in groups.Where(g => g.Week.Any(d => d.UsedMs > 0 || d.WalkedAway > 0)))
        {
            var row = new System.Windows.Controls.Primitives.UniformGrid { Rows = 1, Margin = new(0, 10, 0, 0) };
            foreach (var (n, what) in new[] { (Text.Time(days.Sum(d => d.UsedMs)), "in 7 days"), ($"{days.Sum(d => d.WalkedAway)}", "\"not now\""), ($"{days.Sum(d => d.Breaks)}", "breaks"), ($"{days.Sum(d => d.Extensions)}", "extra time") })
            {
                var c = new StackPanel();
                c.Children.Add(Ui.Words(n, 17, true)); c.Children.Add(Ui.Words(what, 13, soft: true));
                row.Children.Add(c);
            }
            body.Children.Add(Ui.Card(Ui.Words(both ? $"{name} on this PC" : name, 17, true), row));
        }
        if (linked) body.Children.Add(LinkCard());
    }

    /// <summary>Type the phone's code here, or see when the phone was last heard.</summary>
    Border LinkCard()
    {
        var phone = app.Store.Use(s => s.LinkCode == null ? null : s.Phone);
        if (phone != null)
        {
            var remove = Ui.Push("Remove the link", () => { app.Store.Change(s => (s.LinkCode, s.PhoneAddress, s.Phone) = (null, null, null)); lastLook = ""; Draw(); });
            return Ui.Card(Ui.Row(Ui.Words($"{phone.Name}, updated {Text.Ago(phone.At)}", soft: true), remove));
        }
        var code = new TextBox { Width = 220, FontSize = 16, Padding = new(8, 6, 8, 6), CharacterCasing = CharacterCasing.Upper, MaxLength = 20, Text = typedCode };
        System.Windows.Automation.AutomationProperties.SetName(code, "Code from the phone");
        code.TextChanged += (_, _) => typedCode = code.Text;
        var address = new TextBox { Width = 220, FontSize = 16, Padding = new(8, 6, 8, 6), Text = typedAddress };
        System.Windows.Automation.AutomationProperties.SetName(address, "Address of the phone");
        address.TextChanged += (_, _) => typedAddress = address.Text;
        var push = Ui.Push(linking ? "Looking for the phone..." : "Link", async () =>
        {
            if (Wire.Clean(typedCode) is not { } clean) { linkSays = "The code has 12 letters and numbers."; Draw(); return; }
            var at = askAddress && typedAddress.Trim() != "" ? typedAddress.Trim() : null;
            if (at != null && !System.Net.IPAddress.TryParse(at, out _)) { linkSays = "The address looks like 192.168.1.20."; Draw(); return; }
            linking = true; linkSays = ""; Draw();
            var r = await app.Link.Try(clean, at);
            linking = false;
            askAddress |= r == LinkResult.NotFound;
            linkSays = r switch
            {
                LinkResult.Refused => "The phone was found, but the code is not the one it shows now.",
                LinkResult.NotFound => "The phone was not found. Check that it is on the same network with the code on its screen. You can also type its address, shown under the code.",
                _ => "",
            };
            if (r == LinkResult.Ok) typedCode = typedAddress = "";
            Draw();
        }, true);
        push.IsEnabled = !linking; push.Margin = new(10, 0, 0, 0); push.IsDefault = true;
        var row = new WrapPanel { Margin = new(0, 12, 0, 0) };
        row.Children.Add(code);
        if (askAddress) { address.Margin = new(10, 0, 0, 0); row.Children.Add(address); }
        row.Children.Add(push);
        var card = Ui.Card(Ui.Words("Add your phone", 17, true),
            Ui.Gap(Ui.Words("See phone and PC time in one place. On the phone, open Enough, choose Progress, tap \"Link my PC\", and type the code it shows.", soft: true), 6), row);
        if (linkSays != "") ((StackPanel)card.Child).Children.Add(Ui.Gap(Ui.Words(linkSays), 10));
        return card;
    }
    string typedCode = "", typedAddress = "";

    void Edit(Group? g)
    {
        var e = new EditWindow(g) { Owner = this };
        if (e.ShowDialog() != true) return;
        var id = g?.Id ?? Guid.NewGuid().ToString("N");
        var later = app.Store.SaveGroup(id, e.Result == null ? null : e.Result with { Id = id });
        app.Guard.Wake();
        lastLook = ""; Draw();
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

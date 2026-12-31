using System.Diagnostics;
using System.Windows;
using System.Windows.Controls;

namespace Enough;

/// <summary>Edits one group. Result is null when the group is to be deleted.</summary>
public class EditWindow : Window
{
    public Group? Result { get; private set; }

    public EditWindow(Group? old)
    {
        var g = old ?? new Group { Name = "" };
        Title = old == null ? "New group" : g.Name;
        Width = 600; Height = 760; MinWidth = 460; WindowStartupLocation = WindowStartupLocation.CenterOwner; ShowInTaskbar = false;
        var body = new StackPanel { Margin = new(24, 16, 24, 16) };

        var name = new TextBox { Text = g.Name, MaxLength = 40 };
        body.Children.Add(Ui.Card(Ui.Gap(Ui.Words("Name", 16, true), 0, 8), name));

        // Services tick their website and their app together.
        var services = Catalog.Services.Select(k => (k, box: new CheckBox { Content = k.Name, Width = 160, IsChecked = k.Sites.Any(g.Sites.Contains) })).ToList();
        var feeds = Catalog.Feeds.Select(f => (f, box: new CheckBox { Content = f.Name, Width = 160, IsChecked = g.Sites.Contains(f.Key) })).ToList();
        var known = Catalog.Services.SelectMany(k => k.Sites.Concat(k.Apps)).Concat(Catalog.Feeds.Select(f => f.Key)).ToHashSet();
        var others = new WrapPanel();
        var extra = new List<(string Key, bool Site, CheckBox Box)>();
        void Add(string key, bool site, bool on)
        {
            var same = extra.FirstOrDefault(x => x.Key == key && x.Site == site);
            if (same.Box != null) { same.Box.IsChecked = true; return; }
            var box = new CheckBox { Content = Catalog.Label(key), Width = 230, IsChecked = on };
            extra.Add((key, site, box)); others.Children.Add(box);
        }
        foreach (var s in g.Sites.Where(s => !known.Contains(s))) Add(s, true, true);
        foreach (var a in g.Apps.Where(a => !known.Contains(a))) Add(a, false, true);
        foreach (var a in OpenApps().Where(a => !known.Contains(a) && !g.Apps.Contains(a))) Add(a, false, false);

        var address = new TextBox { Width = 260, Margin = new(0, 0, 8, 0) };
        var problem = Ui.Words("", 13, soft: true);
        bool AddSite()
        {
            if (address.Text.Trim() == "") return true;
            var host = Catalog.Host(address.Text);
            if (host == null) { problem.Text = "Write an address like example.com"; return false; }
            if (host.StartsWith("www.")) host = host[4..];
            var service = services.FirstOrDefault(s => s.k.Sites.Contains(host));
            if (service.box != null) service.box.IsChecked = true; else Add(host, true, true);
            address.Text = ""; problem.Text = "";
            return true;
        }
        WrapPanel Wrap(IEnumerable<UIElement> xs) { var w = new WrapPanel(); foreach (var x in xs) w.Children.Add(x); return w; }
        var line = new StackPanel { Orientation = Orientation.Horizontal, Margin = new(0, 8, 0, 4) };
        line.Children.Add(address); line.Children.Add(Ui.Push("Add website", () => AddSite()));
        body.Children.Add(Ui.Card(
            Ui.Gap(Ui.Words("Apps and websites", 16, true), 0, 4), Ui.Gap(Ui.Words("Each one covers the website and its app.", soft: true), 0, 8), Wrap(services.Select(s => s.box)),
            Ui.Gap(Ui.Words("Only the endless videos", 14, true), 14, 4), Wrap(feeds.Select(f => f.box)),
            Ui.Gap(Ui.Words("Other websites, and apps open now", 14, true), 14, 4), others, line, problem));

        // What stays easy to open follows what is ticked above.
        var easy = g.Easy.ToHashSet();
        var easyBoxes = new WrapPanel();
        IEnumerable<string> Keys() => services.Where(s => s.box.IsChecked == true).Select(s => s.k.Name).Concat(extra.Where(x => x.Box.IsChecked == true).Select(x => x.Key));
        void ShowEasy()
        {
            easyBoxes.Children.Clear();
            foreach (var k in Keys())
            {
                var box = new CheckBox { Content = Catalog.Label(k), Width = 160, IsChecked = easy.Contains(k) };
                System.Windows.Automation.AutomationProperties.SetName(box, $"Easy to open: {Catalog.Label(k)}");
                box.Click += (_, _) => { if (box.IsChecked == true) easy.Add(k); else easy.Remove(k); };
                easyBoxes.Children.Add(box);
            }
        }
        // Checked and Unchecked bubble up, so boxes added later are covered as well.
        var members = (UIElement)body.Children[^1];
        members.AddHandler(System.Windows.Controls.Primitives.ToggleButton.CheckedEvent, new RoutedEventHandler((_, _) => ShowEasy()));
        members.AddHandler(System.Windows.Controls.Primitives.ToggleButton.UncheckedEvent, new RoutedEventHandler((_, _) => ShowEasy()));
        others.LayoutUpdated += (_, _) => { if (easyBoxes.Children.Count != Keys().Count()) ShowEasy(); };
        ShowEasy();
        body.Children.Add(Ui.Card(Ui.Gap(Ui.Words("Easy to open when needed", 16, true), 0, 4),
            Ui.Gap(Ui.Words("While blocked, these can still be opened for 5, 15 or 30 minutes. The rest stays blocked, and that time does not use the limit.", soft: true), 0, 8), easyBoxes));

        var listen = new CheckBox { Content = "Don't interrupt while something is playing", IsChecked = g.Listen };
        var always = new CheckBox { Content = "Always blocked, no time at all", IsChecked = g.Always };
        Stepper daily = new(g.DailyMin, 0, 480, 5, "min", "No limit"), weekend = new(g.WeekendMin, 0, 480, 5, "min", "No limit"),
            straight = new(g.StraightMin, 0, 120, 5, "min", "No limit"), rest = new(g.BreakMin, 5, 120, 5, "min"), pause = new(g.PauseSec, 0, 30, 2, "sec", "Off");
        body.Children.Add(Ui.Card(Ui.Gap(Ui.Words("Limits", 16, true), 0, 8), always,
            Ui.Row(Ui.Words("Time per weekday"), daily), Ui.Row(Ui.Words("Time per weekend day"), weekend),
            Ui.Row(Ui.Words("Time in one go"), straight), Ui.Row(Ui.Words("Then block for"), rest), Ui.Row(Ui.Words("Pause before opening"), pause),
            Ui.Gap(listen, 10), Ui.Words("If a video or podcast is playing, limits wait until it stops. Skipping is fine. Not on social sites, Shorts or Reels.", 13, soft: true)));

        var quiet = new CheckBox { Content = "Block at these hours every day", IsChecked = g.QuietOn };
        Stepper from = new(g.QuietStart, 0, 1439, 30, ":"), to = new(g.QuietEnd, 0, 1439, 30, ":");
        body.Children.Add(Ui.Card(Ui.Gap(Ui.Words("Quiet hours", 16, true), 0, 8), quiet, Ui.Row(Ui.Words("From"), from), Ui.Row(Ui.Words("Until"), to)));

        var levels = new[] { "Gentle: 5 more minutes any time, changes start right away", "Firm: 5 more minutes once a day, easier rules start tomorrow", "Strict: no extra time, easier rules start tomorrow" }
            .Select((t, i) => new RadioButton { Content = t, GroupName = "level", IsChecked = (int)g.Strictness == i }).ToList();
        body.Children.Add(Ui.Card([Ui.Gap(Ui.Words("How strict", 16, true), 0, 8), .. levels]));

        var save = Ui.Push("Save", () =>
        {
            if (!AddSite()) return;
            HashSet<string> sites = [], apps = [];
            foreach (var (k, box) in services.Where(s => s.box.IsChecked == true)) { sites.UnionWith(k.Sites); apps.UnionWith(k.Apps); }
            foreach (var (f, box) in feeds.Where(f => f.box.IsChecked == true)) sites.Add(f.Key);
            foreach (var x in extra.Where(x => x.Box.IsChecked == true)) (x.Site ? sites : apps).Add(x.Key);
            if (sites.Count + apps.Count == 0) { problem.Text = "Choose at least one app or website"; problem.BringIntoView(); return; }
            Result = g with
            {
                Name = name.Text.Trim() is { Length: > 0 } n ? n : "My group", Sites = sites, Apps = apps, Always = always.IsChecked == true,
                DailyMin = daily.Value, WeekendMin = weekend.Value, StraightMin = straight.Value, BreakMin = rest.Value, PauseSec = pause.Value, Listen = listen.IsChecked == true, Easy = easy,
                QuietOn = quiet.IsChecked == true, QuietStart = from.Value, QuietEnd = to.Value, Strictness = (Strictness)levels.FindIndex(l => l.IsChecked == true),
            };
            DialogResult = true;
        }, true);
        var bar = new StackPanel { Orientation = Orientation.Horizontal, Margin = new(24, 12, 24, 16) };
        bar.Children.Add(save);
        bar.Children.Add(Ui.Push("Cancel", () => DialogResult = false));
        if (old != null) bar.Children.Add(Ui.Push("Delete group", () => { Result = null; DialogResult = true; }));

        var all = new DockPanel();
        DockPanel.SetDock(bar, Dock.Bottom);
        all.Children.Add(bar);
        all.Children.Add(new ScrollViewer { Content = body, VerticalScrollBarVisibility = ScrollBarVisibility.Auto });
        Content = all;
    }

    /// <summary>Programs with a window right now, except Windows itself and browsers.</summary>
    static List<string> OpenApps()
    {
        var names = new SortedSet<string>();
        foreach (var p in Process.GetProcesses())
            using (p)
                try { if (p.MainWindowHandle != 0 && Win.IsWindowVisible(p.MainWindowHandle) && !Win.Cloaked(p.MainWindowHandle)) names.Add(Win.Program(p.MainWindowHandle)); }
                catch (InvalidOperationException) { }
        return names.Where(n => n != "" && !Catalog.OffLimits.Contains(n) && !Catalog.Browsers.Contains(n)).ToList();
    }
}

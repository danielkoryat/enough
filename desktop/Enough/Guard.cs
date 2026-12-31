using System.Windows.Threading;

namespace Enough;

/// <summary>Sees which app or site is in front, counts its time, and covers it when a rule says so.</summary>
public class Guard(Store store, Dispatcher ui)
{
    /// <summary>Something limited in one window. Top is where the page starts below the browser's own buttons.</summary>
    record Target(nint Window, Group Group, string Member, bool Site, int Top, string? Page);
    record Shown(Target Target, Verdict Verdict, Cover Cover);

    /// <summary>With no mouse or keyboard for this long, nobody is there. Long enough for a video.</summary>
    const long Away = 10 * Engine.Min;

    readonly AddressReader addresses = new();
    readonly Dictionary<nint, Shown> covers = [];
    readonly AutoResetEvent wake = new(false);
    readonly Visits visits = new();
    Listening? listening;
    /// <summary>Something limited is being opened, so the numbers of both devices should be fresh.</summary>
    public event Action? Opening;
    long lastTick, lastSave;

    public void Start() => new Thread(Run) { IsBackground = true, Name = "guard" }.Start();

    /// <summary>Look again now, for example after a rule changed.</summary>
    public void Wake() => wake.Set();

    void Run()
    {
        while (true)
        {
            try { Look(); }
            catch (Exception e) { Log.Write(e); } // One bad window must not switch the limits off.
            wake.WaitOne(300);
        }
    }

    void Look()
    {
        var now = Store.Now;
        var day = Store.Today;
        if (store.Use(s => s.Pending.Values.Any(p => p.Day <= day))) store.Change(s => s.RollTo(day));

        var clock = Environment.TickCount64;
        var delta = lastTick == 0 ? 0 : Math.Clamp(clock - lastTick, 0, 3000);
        lastTick = clock;

        var front = Win.Foreground();
        // Sound that goes on behind another window is still the same listening.
        if (listening != null && now - listening.HeardAt > 2000)
            listening = Sound.From(null) ? listening with { HeardAt = now } : now - listening.HeardAt < Listening.Rest ? listening : null;
        // A blocked window stays covered while another window is used.
        foreach (var h in covers.Keys.Append(front).Where(h => h != 0).Distinct().ToList())
        {
            var t = Win.IsWindow(h) && Win.IsWindowVisible(h) && !Win.IsIconic(h) && !Win.Cloaked(h) ? Find(h) : null;
            if (t == null) { Uncover(h, left: true); continue; }
            if (Needed(t, now) is > 0 and var until)
            {
                Uncover(h, left: false);
                if (h == front && Win.IdleMs() < Away) CountNeeded(t, day, now, delta, until);
                continue;
            }
            Verdict Judge(bool hears) => store.Use(s => Engine.Judge(t.Group, s.LiveOf(t.Group.Id), s.Stat(t.Group.Id, day), now, TimeZoneInfo.Local, Store.IsWeekend(day), s.FocusUntil, hears));
            var v = Judge(false);
            if (h == front && (listening == null || listening.Group == t.Group.Id))
            {
                var over = v is Verdict.Blocked || store.Use(s => t.Group.StraightMin > 0 && s.LiveOf(t.Group.Id).SessionMs >= t.Group.StraightMin * Engine.Min);
                // The next video by itself, with nobody at the PC, is still the same listening.
                var page = t.Page != null && Win.IdleMs() > Engine.Min && listening != null ? listening.Page : t.Page;
                listening = Listening.Next(listening, t.Group, page, Sound.From(Win.Program(h)), !covers.ContainsKey(h) && v is Verdict.Allow, over, now);
            }
            if (listening?.Group == t.Group.Id) v = Judge(true);
            if (v is Verdict.Allow)
            {
                Uncover(h, left: false);
                if (h == front && Win.IdleMs() < Away) Count(t, day, now, delta);
            }
            else Show(t, v, day);
        }
        if (clock - lastSave > 10_000) { lastSave = clock; store.Save(); }
    }

    Target? Find(nint h)
    {
        var program = Win.Program(h);
        if (program == "" || Catalog.OffLimits.Contains(program)) return null;
        var groups = store.Use(s => s.Groups.ToList());
        if (Catalog.Browsers.Contains(program))
        {
            if (groups.All(g => g.Sites.Count == 0)) return null;
            var (url, bottom) = addresses.Read(h);
            return groups.Select(g => (g, site: Catalog.Match(url, g.Sites))).Where(x => x.site != null)
                .Select(x => new Target(h, x.g, x.site!, true, bottom, Catalog.IsScrolling(x.site!) || Catalog.InFeed(url) ? null : Catalog.Page(url!))).FirstOrDefault();
        }
        return groups.Where(g => g.Apps.Contains(program)).Select(g => new Target(h, g, program, false, 0, Catalog.IsScrolling(program) ? null : program)).FirstOrDefault();
    }

    /// <summary>Until when this is open because the user needs it, or 0.</summary>
    long Needed(Target t, long now)
    {
        var key = Catalog.Key(t.Member);
        var until = store.Use(s => s.OpenUntil.GetValueOrDefault(key));
        return Engine.IsNeeded(t.Group, key, until, now) ? until : 0;
    }

    void CountNeeded(Target t, int day, long now, long delta, long until)
    {
        var id = t.Group.Id;
        var starts = visits.Starts(id + t.Member, now);
        store.Use(s =>
        {
            var stat = s.Stat(id, day);
            var next = (stat with { NeededMs = stat.NeededMs + delta }).Plus(t.Member, DateTime.Now.Hour, delta);
            s.Put(id, day, (s.LiveOf(id), starts ? next.Opened(t.Member) : next));
            return 0;
        });
        if (starts) Opening?.Invoke();
        var left = until - now;
        if (left <= Engine.Min && left + delta > Engine.Min) ui.BeginInvoke(() => Notice.Over(t.Window, t.Top, $"1 minute left in {Catalog.Label(t.Member)}"));
    }

    void Count(Target t, int day, long now, long delta)
    {
        var g = t.Group;
        var weekend = Store.IsWeekend(day);
        var warn = false;
        var starts = visits.Starts(g.Id + t.Member, now);
        var blocked = store.Use(s =>
        {
            var v = (s.LiveOf(g.Id), s.Stat(g.Id, day));
            if (!Engine.InVisit(v.Item1, now)) v = Engine.Enter(g, v.Item1, v.Item2, now);
            var (live, stat) = Engine.Tick(g, v.Item1, v.Item2, now, delta, listening?.Group == g.Id);
            var next = stat.Plus(t.Member, DateTime.Now.Hour, delta);
            s.Put(g.Id, day, (live, starts ? next.Opened(t.Member) : next));
            warn = listening?.Group != g.Id && Engine.Remaining(g, v.Item1, v.Item2, now, weekend) > Engine.Min
                && Engine.Remaining(g, live, stat, now, weekend) is > 0 and <= Engine.Min;
            return live.BreakUntil > now && v.Item1.BreakUntil <= now;
        });
        if (starts) Opening?.Invoke();
        if (warn) ui.BeginInvoke(() => Notice.Over(t.Window, t.Top, $"1 minute left in {g.Name}"));
        if (!blocked) return;
        store.Save(); // A break must survive a restart.
        wake.Set();
    }

    void Show(Target t, Verdict v, int day)
    {
        if (covers.TryGetValue(t.Window, out var old))
        {
            // The pause length grows with each open, so compare its kind only.
            var same = old.Target.Group.Id == t.Group.Id && old.Target.Member == t.Member && (v is Verdict.Pause ? old.Verdict is Verdict.Pause : v == old.Verdict);
            if (same) { covers[t.Window] = old with { Target = t }; ui.Invoke(() => old.Cover.Follow(t.Top)); return; }
            Uncover(t.Window, left: false);
        }
        Opening?.Invoke();
        var stat = store.Use(s => s.Stat(t.Group.Id, day));
        ui.Invoke(() =>
        {
            var c = new Cover(t.Window, t.Site, t.Group, Catalog.Label(t.Member), v, stat, Store.IsWeekend(day), Engine.CanNeed(t.Group, Catalog.Key(t.Member)),
                () => store.Use(s => Devices.Seen(Catalog.Label(t.Member), t.Group, s.Stat(t.Group.Id, day), s.LinkCode == null ? null : s.Phone, day)));
            c.Leave += () => Task.Run(() => Close(t));
            c.Go += () => Go(t, v, day);
            c.Need += m =>
            {
                store.Change(s => s.OpenUntil[Catalog.Key(t.Member)] = Store.Now + m * Engine.Min);
                Task.Run(() => Win.BringToFront(t.Window));
                Wake();
            };
            c.Follow(t.Top);
            covers[t.Window] = new(t, v, c);
        });
    }

    void Uncover(nint h, bool left)
    {
        if (!covers.Remove(h, out var c)) return;
        ui.Invoke(c.Cover.Close);
        // Closing the page during the pause is walking away.
        if (left && c.Verdict is Verdict.Pause)
            store.Change(s =>
            {
                var id = c.Target.Group.Id;
                var stat = s.Stat(id, Store.Today);
                s.Put(id, Store.Today, (s.LiveOf(id), stat with { WalkedAway = stat.WalkedAway + 1 }));
            });
    }

    void Go(Target t, Verdict v, int day)
    {
        store.Change(s =>
        {
            var id = t.Group.Id;
            s.Put(id, day, v is Verdict.Pause
                ? Engine.Enter(t.Group, s.LiveOf(id), s.Stat(id, day), Store.Now)
                : Engine.Extend(s.LiveOf(id), s.Stat(id, day), Store.Now));
        });
        Task.Run(() => Win.BringToFront(t.Window));
        Wake();
    }

    void Close(Target t)
    {
        try
        {
            if (!t.Site) { Win.Minimize(t.Window); Wake(); return; }
            // Check the tab again right before the key press, so no other tab gets closed.
            if (Win.BringToFront(t.Window) && Catalog.Match(new AddressReader().Read(t.Window).Url, t.Group.Sites) == t.Member) Win.CloseTab();
            Wake();
        }
        catch (Exception e) { Log.Write(e); }
    }
}

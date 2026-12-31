using System.IO;
using Xunit;

namespace Enough.Tests;

public class EngineTests
{
    static readonly TimeZoneInfo Z = TimeZoneInfo.Utc;
    static long At(int h, int m = 0, int d = 7) => new DateTimeOffset(2026, 1, d, h, m, 0, TimeSpan.Zero).ToUnixTimeMilliseconds();
    static readonly Group G = new() { Id = "s", Name = "Social", Apps = ["a"], Sites = ["x.com"], DailyMin = 30, WeekendMin = 60, StraightMin = 10, BreakMin = 5 };
    static readonly Verdict Allow = new Verdict.Allow();

    static (Live L, DayStat S) Use(Group g, long from, int seconds)
    {
        var s = Engine.Enter(g, new(), new(), from);
        for (var i = 1; i <= seconds; i++)
        {
            if (Engine.Judge(g, s.Item1, s.Item2, from + i * 1000, Z, false) != Allow) break;
            s = Engine.Tick(g, s.Item1, s.Item2, from + i * 1000, 1000);
        }
        return s;
    }
    static Verdict V(Group g, (Live L, DayStat S) s, long now, bool weekend = false, long focus = 0) => Engine.Judge(g, s.L, s.S, now, Z, weekend, focus);

    [Fact] public void First_open_pauses_then_allows()
    {
        Assert.Equal(new Verdict.Pause(6), V(G, (new(), new()), At(12)));
        Assert.Equal(Allow, V(G, Engine.Enter(G, new(), new(), At(12)), At(12) + 1000));
    }

    [Fact] public void Only_what_is_on_the_easy_list_opens_when_needed()
    {
        Assert.True(Engine.IsNeeded(G, "LinkedIn", At(12, 5), At(12)));
        Assert.False(Engine.IsNeeded(G, "LinkedIn", At(12, 5), At(12, 5)));
        Assert.False(Engine.IsNeeded(G, "Instagram", At(12, 5), At(12)));
        Assert.False(Engine.IsNeeded(G with { Always = true }, "LinkedIn", At(12, 5), At(12)));
        Assert.True(Engine.IsLooser(G, G with { Easy = ["LinkedIn", "X"] }));
        Assert.False(Engine.IsLooser(G, G with { Easy = [] }));
        Assert.Equal("LinkedIn", Catalog.Key("linkedin"));
        Assert.Equal("LinkedIn", Catalog.Key("linkedin.com"));
        Assert.Equal("news.com", Catalog.Key("news.com"));
        // Groups saved before this existed get LinkedIn too.
        Assert.Contains("LinkedIn", System.Text.Json.JsonSerializer.Deserialize<Group>("{\"Id\":\"s\"}")!.Easy);
    }

    [Fact] public void Ten_minutes_straight_blocks_for_five()
    {
        var s = Use(G, At(12), 3600);
        Assert.Equal(10 * Engine.Min, s.S.UsedMs);
        Assert.Equal(new Verdict.Blocked(Reason.Break, At(12, 15)), V(G, s, At(12, 14)));
        Assert.IsType<Verdict.Pause>(V(G, s, At(12, 15)));
    }

    [Fact] public void Only_a_real_rest_resets_the_straight_timer()
    {
        var s = Use(G, At(12), 8 * 60);
        Assert.Equal(8 * Engine.Min, Engine.Enter(G, s.L, s.S, At(12, 12)).Item1.SessionMs);
        Assert.Equal(0, Engine.Enter(G, s.L, s.S, At(12, 13)).Item1.SessionMs);
    }

    [Fact] public void Daily_limit_lasts_until_four_and_weekend_differs()
    {
        var s = (new Live(GateOpen: true, LastSeenAt: At(12)), new DayStat { UsedMs = 30 * Engine.Min });
        Assert.Equal(new Verdict.Blocked(Reason.Daily, At(4, 0, 8)), V(G, s, At(12)));
        Assert.Equal(Allow, V(G, s, At(12), weekend: true));
        Assert.Equal(Engine.Day(At(23), Z), Engine.Day(At(3, 59, 8), Z));
        Assert.Equal(Engine.Day(At(12), Z) + 1, Engine.Day(At(4, 0, 8), Z));
    }

    [Fact] public void Quiet_hours_cross_midnight()
    {
        var q = G with { QuietOn = true, QuietStart = 22 * 60, QuietEnd = 7 * 60 };
        Assert.Equal(At(7, 0, 8), Engine.QuietUntil(q, At(23), Z));
        Assert.Equal(At(7), Engine.QuietUntil(q, At(6, 59), Z));
        Assert.Null(Engine.QuietUntil(q, At(7), Z));
    }

    [Fact] public void Extension_gives_five_minutes_and_pushes_the_break_back()
    {
        var s = Use(G, At(12), 3600);
        Assert.True(Engine.CanExtend(G, s.S));
        var e = Engine.Extend(s.L, s.S, At(12, 11));
        Assert.False(Engine.CanExtend(G, e.Item2));
        Assert.True(Engine.CanExtend(G with { Strictness = Strictness.Gentle }, e.Item2));
        Assert.False(Engine.CanExtend(G with { Strictness = Strictness.Strict }, s.S));
        Assert.Equal(Allow, V(G, e, At(12, 15)));
        Assert.Equal(new Verdict.Blocked(Reason.Break, At(12, 20)), V(G, e, At(12, 16)));
    }

    [Fact] public void Pause_grows_and_is_capped()
    {
        Assert.Equal(6, Engine.PauseSeconds(G, new() { Opens = 5 }));
        Assert.Equal(10, Engine.PauseSeconds(G, new() { Opens = 7 }));
        Assert.Equal(20, Engine.PauseSeconds(G, new() { Opens = 99 }));
    }

    [Fact] public void Loosening_waits_tightening_does_not()
    {
        var old = G with { CreatedAt = At(1), QuietOn = true };
        var now = At(12);
        Assert.False(Engine.MustWait(old, old with { DailyMin = 20, BreakMin = 10 }, now));
        Assert.False(Engine.MustWait(old, old with { QuietStart = 22 * 60 }, now));
        Assert.False(Engine.MustWait(old, old with { Sites = ["x.com", "facebook.com"] }, now));
        foreach (var next in new[] { old with { DailyMin = 0 }, old with { StraightMin = 15 }, old with { Apps = [] }, old with { QuietEnd = 6 * 60 },
                     old with { QuietOn = false }, old with { Strictness = Strictness.Gentle }, null })
            Assert.True(Engine.MustWait(old, next, now));
        Assert.False(Engine.MustWait(old with { CreatedAt = now }, null, now));
        Assert.True(Engine.MustWait(old with { Always = true }, old, now));
    }

    [Fact] public void Always_blocked_and_focus()
    {
        var open = (new Live(GateOpen: true, LastSeenAt: At(12)), new DayStat());
        Assert.Equal(new Verdict.Blocked(Reason.Always, 0), V(G with { Always = true }, open, At(12)));
        Assert.Equal(new Verdict.Blocked(Reason.Focus, At(13)), V(G, open, At(12), focus: At(13)));
        Assert.Equal(Allow, V(G, open, At(12), focus: At(11)));
    }

    static Listening? Hear(Listening? old, long now, string? page = "v", bool playing = true, bool allowed = true, bool blocked = false, Group? g = null) =>
        Listening.Next(old, g ?? G, page, playing, allowed, blocked, now);

    [Fact] public void Listening_is_never_interrupted_and_the_break_comes_after()
    {
        var s = Engine.Enter(G, new(), new(), At(12));
        for (var i = 1; i <= 40 * 60; i++)
        {
            var now = At(12) + i * 1000;
            Assert.Equal(Allow, Engine.Judge(G, s.Item1, s.Item2, now, Z, false, 0, true));
            s = Engine.Tick(G, s.Item1, s.Item2, now, 1000, true);
        }
        Assert.Equal(0, s.Item2.Breaks);
        Assert.IsType<Verdict.Blocked>(V(G, s, At(12, 40)));
        Assert.Equal(1, Engine.Tick(G, s.Item1, s.Item2, At(12, 41), 1000).Item2.Breaks);
    }

    [Fact] public void Skips_and_short_stops_keep_listening_browsing_past_a_limit_ends_it()
    {
        var l = Hear(null, At(12));
        Assert.Equal(l, Hear(l, At(12, 4), playing: false, blocked: true));
        Assert.Equal(At(12, 4), Hear(l, At(12, 4), blocked: true)!.HeardAt);
        Assert.Null(Hear(l, At(12, 5), playing: false, blocked: true));
        Assert.Null(Hear(l, At(12, 1), page: null, blocked: true));
        Assert.Null(Hear(l, At(12, 1), page: "other", blocked: true));
        Assert.Equal("other", Hear(l, At(12, 1), page: "other")!.Page);
    }

    [Fact] public void Listening_cannot_open_a_block_or_focus()
    {
        Assert.Null(Hear(null, At(12), allowed: false, blocked: true));
        Assert.Null(Hear(null, At(12), page: null));
        Assert.Null(Hear(null, At(12), playing: false));
        Assert.Null(Hear(null, At(12), g: G with { Listen = false }));
        Assert.Null(Hear(null, At(12), g: G with { Always = true }));
        Assert.Equal(new Verdict.Blocked(Reason.Focus, At(13)), Engine.Judge(G, new(), new(), At(12), Z, false, At(13), true));
        Assert.True(Engine.MustWait(G with { CreatedAt = 1, Listen = false }, G with { CreatedAt = 1 }, At(12)));
    }

    [Theory]
    [InlineData("https://www.facebook.com/x?y=instagram.com", "facebook.com")]
    [InlineData("facebook.com", "facebook.com")]
    [InlineData("instagram.com/someone/", "instagram.com")]
    [InlineData("linkedin.com/feed/", "linkedin.com")]
    [InlineData("google.com/search?q=facebook.com", null)]
    [InlineData("notfacebook.com", null)]
    [InlineData("Search Google or type a URL", null)]
    [InlineData("chrome://settings", null)]
    [InlineData("", null)]
    [InlineData(null, null)]
    public void Addresses(string? url, string? site) => Assert.Equal(site, Catalog.Match(url, ["facebook.com", "instagram.com", "linkedin.com"]));

    [Theory]
    [InlineData("youtube.com/shorts/Dje", "feed:youtube")]
    [InlineData("https://www.instagram.com/someone/reel/abc?x=1", "feed:instagram")]
    [InlineData("facebook.com/reel/123", "feed:facebook")]
    [InlineData("youtube.com/watch?v=shorts", null)]
    [InlineData("instagram.com/direct/inbox", null)]
    public void Feeds(string url, string? key) => Assert.Equal(key, Catalog.Match(url, Catalog.Feeds.Select(f => f.Key)));

    [Fact] public void Sound_on_social_sites_is_not_listening()
    {
        foreach (var m in new[] { "instagram.com", "facebook.com", "linkedin", "tiktok.com", "feed:youtube" }) Assert.True(Catalog.IsScrolling(m), m);
        foreach (var m in new[] { "youtube.com", "netflix.com", "discord", "example.com" }) Assert.False(Catalog.IsScrolling(m), m);
    }

    [Fact] public void Time_left_is_the_nearest_limit()
    {
        Assert.Equal(6 * Engine.Min, Engine.Remaining(G, new(SessionMs: 4 * Engine.Min), new() { UsedMs = 5 * Engine.Min }, At(12), false));
        Assert.Equal(2 * Engine.Min, Engine.Remaining(G, new(), new() { UsedMs = 28 * Engine.Min }, At(12), false));
        Assert.Null(Engine.Remaining(G with { DailyMin = 0, StraightMin = 0 }, new(), new(), At(12), false));
    }

    [Fact] public void A_jump_inside_a_video_is_the_same_page()
    {
        Assert.Equal("aqz-KE", Catalog.Page("youtube.com/watch?v=aqz-KE&themeRefresh=1"));
        Assert.Equal("aqz-KE", Catalog.Page("https://www.youtube.com/watch?list=x&v=aqz-KE&t=300s"));
        Assert.Equal("youtube.com/", Catalog.Page("youtube.com/"));
    }

    [Fact] public void Store_survives_a_restart_and_delays_loosening()
    {
        var dir = Path.Combine(Path.GetTempPath(), "enough-test-" + Guid.NewGuid());
        try
        {
            var a = new Store(dir);
            Assert.False(a.SaveGroup("s", G));
            a.Change(s => { s.Groups[0] = s.Groups[0] with { CreatedAt = 1 }; s.Put("s", 5, (new(1, 2, true, 3, 4), new DayStat { UsedMs = 9 }.Plus("x.com", 8, 9))); });
            Assert.True(a.SaveGroup("s", G with { DailyMin = 90 }));
            var b = new Store(dir);
            b.Use(s =>
            {
                Assert.Equal(new Live(1, 2, true, 3, 4), s.LiveOf("s"));
                Assert.Equal(9, s.Stat("s", 5).By["x.com"]);
                Assert.Equal(30, s.Groups[0].DailyMin);
                Assert.Contains("a", s.Groups[0].Apps);
                s.RollTo(Store.Today); Assert.Equal(30, s.Groups[0].DailyMin);
                s.RollTo(Store.Today + 1); Assert.Equal(90, s.Groups[0].DailyMin);
                return 0;
            });
        }
        finally { Directory.Delete(dir, true); }
    }
}

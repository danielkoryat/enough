namespace Enough;

// The same rules as Engine.kt in the Android app. Change them in both places.

public enum Strictness { Gentle, Firm, Strict }
public enum Reason { Always, Focus, Quiet, Daily, Break }

/// <summary>Apps and websites that share one time budget. Apps are program names in lower case, without ".exe".</summary>
public record Group
{
    public string Id { get; init; } = "";
    public string Name { get; init; } = "";
    public HashSet<string> Apps { get; init; } = [];
    public HashSet<string> Sites { get; init; } = [];
    public int DailyMin { get; init; } = 45;     // 0 = no daily limit
    public int WeekendMin { get; init; } = 45;
    public int StraightMin { get; init; } = 10;  // 0 = no straight-use limit
    public int BreakMin { get; init; } = 10;
    public int PauseSec { get; init; } = 6;      // 0 = no pause before opening
    public bool Always { get; init; }
    /// <summary>Never covered in the middle of something that is playing. See Listening.</summary>
    public bool Listen { get; init; } = true;
    /// <summary>Services or apps that can still be opened for a few minutes while blocked. See Engine.IsNeeded.</summary>
    public HashSet<string> Easy { get; init; } = ["LinkedIn"];
    public bool QuietOn { get; init; }
    public int QuietStart { get; init; } = 22 * 60 + 30; // minute of day
    public int QuietEnd { get; init; } = 7 * 60;
    public Strictness Strictness { get; init; } = Strictness.Firm;
    public long CreatedAt { get; init; }

    public int LimitFor(bool weekend) => weekend ? WeekendMin : DailyMin;
}

public record Live(long SessionMs = 0, long LastSeenAt = 0, bool GateOpen = false, long BreakUntil = 0, long PassUntil = 0);

public record DayStat
{
    public long UsedMs { get; init; }
    public int Opens { get; init; }
    public int WalkedAway { get; init; }
    public int Breaks { get; init; }
    public int Extensions { get; init; }
    public Dictionary<string, long> By { get; init; } = [];
    /// <summary>Per hour of the day. Counted since 0.2.</summary>
    public Dictionary<int, long> Hours { get; init; } = [];
    /// <summary>Time opened as needed during a block. It is in By and Hours, but not in UsedMs.</summary>
    public long NeededMs { get; init; }
    /// <summary>Times each app or website was opened. Opens is for the whole group and only sets the length of the pause. Counted since 0.4.</summary>
    public Dictionary<string, int> OpenBy { get; init; } = [];

    public DayStat Opened(string member) => this with { OpenBy = new(OpenBy) { [member] = OpenBy.GetValueOrDefault(member) + 1 } };

    public DayStat Plus(string member, int hour, long ms) => this with
    {
        By = new(By) { [member] = By.GetValueOrDefault(member) + ms }, Hours = new(Hours) { [hour] = Hours.GetValueOrDefault(hour) + ms },
    };
}

/// <summary>Tells when an app or website is opened, and not just still open or back after a moment away.</summary>
public class Visits
{
    readonly Dictionary<string, long> seen = [];

    public bool Starts(string key, long now)
    {
        var going = seen.TryGetValue(key, out var last) && now - last is >= 0 and < Engine.VisitGap;
        seen[key] = now;
        return !going;
    }
}

public abstract record Verdict
{
    public sealed record Allow : Verdict;
    public sealed record Pause(int Seconds) : Verdict;
    public sealed record Blocked(Reason Reason, long Until) : Verdict;
}

/// <summary>
/// Something the user is listening to, such as a long video while washing the dishes. It starts only while the group is
/// allowed, so it cannot open a block, and then holds every limit back until the sound has really stopped.
/// </summary>
public record Listening(string Group, string Page, long HeardAt)
{
    /// <summary>Long enough to pause, skip a part or answer someone.</summary>
    public const long Rest = 5 * Engine.Min;

    /// <param name="page">What is playing, or null in an endless feed or while the user is browsing.</param>
    /// <param name="allowed">The group was not covered a moment ago.</param>
    /// <param name="blocked">A limit is being held back. Browsing ends the hold only then.</param>
    public static Listening? Next(Listening? old, Group g, string? page, bool playing, bool allowed, bool blocked, long now)
    {
        var going = old != null && old.Group == g.Id && now - old.HeardAt is >= 0 and < Rest ? old : null;
        if (!g.Listen || g.Always) return null;
        if (blocked && (page == null || going == null || page != going.Page)) return null;
        return playing && page != null && (going != null || allowed) ? new(g.Id, page, now) : going;
    }
}

/// <summary>All the rules. No Windows and no clock in here, so every rule can be tested.</summary>
public static class Engine
{
    public const long Min = 60_000;
    public const long VisitGap = Min;          // Leaving for less than this is the same visit.
    public const int ExtensionMin = 5;
    public const int DayStartHour = 4;         // Late-night scrolling gets no fresh budget at midnight.
    public const long SetupGrace = 60 * Min;   // Setup mistakes can be fixed right away.

    static DateTime Local(long now, TimeZoneInfo z) => TimeZoneInfo.ConvertTime(DateTimeOffset.FromUnixTimeMilliseconds(now), z).DateTime;

    static long Ms(DateTime local, TimeZoneInfo z)
    {
        while (z.IsInvalidTime(local)) local = local.AddMinutes(15); // the hour skipped when clocks go forward
        return new DateTimeOffset(local, z.GetUtcOffset(local)).ToUnixTimeMilliseconds();
    }

    public static int Day(long now, TimeZoneInfo z) => DateOnly.FromDateTime(Local(now, z).AddHours(-DayStartHour)).DayNumber;

    public static long DayStart(int day, TimeZoneInfo z) => Ms(DateOnly.FromDayNumber(day).ToDateTime(new TimeOnly(DayStartHour, 0)), z);

    /// <summary>When the current quiet window ends, or null if it is not quiet time.</summary>
    public static long? QuietUntil(Group g, long now, TimeZoneInfo z)
    {
        if (!g.QuietOn || g.QuietStart == g.QuietEnd) return null;
        var today = Local(now, z).Date;
        for (var back = 0; back <= 1; back++)
        {
            var from = today.AddDays(-back);
            var to = g.QuietEnd > g.QuietStart ? from : from.AddDays(1);
            long start = Ms(from.AddMinutes(g.QuietStart), z), end = Ms(to.AddMinutes(g.QuietEnd), z);
            if (now >= start && now < end) return end;
        }
        return null;
    }

    public static bool InVisit(Live l, long now) => l.GateOpen && now - l.LastSeenAt is >= 0 and < VisitGap;

    public static Verdict Judge(Group g, Live l, DayStat s, long now, TimeZoneInfo z, bool weekend, long focusUntil = 0, bool listening = false)
    {
        if (now < l.PassUntil) return new Verdict.Allow();
        if (g.Always) return new Verdict.Blocked(Reason.Always, 0);
        if (now < focusUntil) return new Verdict.Blocked(Reason.Focus, focusUntil);
        if (listening) return new Verdict.Allow();
        if (QuietUntil(g, now, z) is { } quiet) return new Verdict.Blocked(Reason.Quiet, quiet);
        var limit = g.LimitFor(weekend);
        if (limit > 0 && s.UsedMs >= limit * Min) return new Verdict.Blocked(Reason.Daily, DayStart(Day(now, z) + 1, z));
        if (now < l.BreakUntil) return new Verdict.Blocked(Reason.Break, l.BreakUntil);
        if (g.PauseSec > 0 && !InVisit(l, now)) return new Verdict.Pause(PauseSeconds(g, s));
        return new Verdict.Allow();
    }

    /// <summary>People get used to a fixed wait, so it grows by 2 s for each open after the fifth.</summary>
    public static int PauseSeconds(Group g, DayStat s) => Math.Min(g.PauseSec + 2 * Math.Max(0, s.Opens - 5), Math.Max(20, g.PauseSec));

    /// <summary>A new visit begins. The straight-use timer resets only after a real rest.</summary>
    public static (Live, DayStat) Enter(Group g, Live l, DayStat s, long now)
    {
        var rested = l.LastSeenAt == 0 || now - l.LastSeenAt >= g.BreakMin * Min;
        return (l with { GateOpen = true, LastSeenAt = now, SessionMs = rested ? 0 : l.SessionMs }, s with { Opens = s.Opens + 1 });
    }

    /// <summary>Adds use, and starts a break when the straight-use limit is reached. While listening the break waits.</summary>
    public static (Live, DayStat) Tick(Group g, Live l, DayStat s, long now, long delta, bool listening = false)
    {
        var used = s with { UsedMs = s.UsedMs + delta };
        if (now < l.PassUntil) return (l with { LastSeenAt = now }, used);
        var session = l.SessionMs + delta;
        if (!listening && g.StraightMin > 0 && session >= g.StraightMin * Min)
            return (l with { SessionMs = 0, LastSeenAt = now, GateOpen = false, BreakUntil = now + g.BreakMin * Min }, used with { Breaks = used.Breaks + 1 });
        return (l with { SessionMs = session, LastSeenAt = now }, used);
    }

    public static readonly int[] NeedMin = [5, 15, 30];

    public static bool CanNeed(Group g, string key) => g.Easy.Contains(key) && !g.Always;

    /// <summary>True while the user has opened this one app or site as needed. The rest of the group stays blocked, and no limit is used.</summary>
    public static bool IsNeeded(Group g, string key, long until, long now) => now < until && CanNeed(g, key);

    public static bool CanExtend(Group g, DayStat s) => g.Strictness switch
    {
        Strictness.Gentle => true,
        Strictness.Firm => s.Extensions < 1,
        _ => false,
    };

    /// <summary>Five more minutes. A running break is pushed back by the same amount, not skipped.</summary>
    public static (Live, DayStat) Extend(Live l, DayStat s, long now)
    {
        const long ms = ExtensionMin * Min;
        return (l with { PassUntil = now + ms, GateOpen = true, LastSeenAt = now, BreakUntil = l.BreakUntil > now ? l.BreakUntil + ms : l.BreakUntil },
            s with { Extensions = s.Extensions + 1 });
    }

    /// <summary>Time left before a limit blocks this group, or null if none will.</summary>
    public static long? Remaining(Group g, Live l, DayStat s, long now, bool weekend)
    {
        if (now < l.PassUntil) return l.PassUntil - now;
        long? day = g.LimitFor(weekend) is > 0 and var m ? m * Min - s.UsedMs : null;
        long? straight = g.StraightMin > 0 ? g.StraightMin * Min - l.SessionMs : null;
        return day is { } d && straight is { } t ? Math.Min(d, t) : day ?? straight;
    }

    /// <summary>True if any part of <paramref name="b"/> gives more room than <paramref name="a"/>.</summary>
    public static bool IsLooser(Group a, Group b)
    {
        var fewer = b.Strictness < a.Strictness || !b.Apps.IsSupersetOf(a.Apps) || !b.Sites.IsSupersetOf(a.Sites);
        if (b.Always) return fewer;
        if (a.Always) return true;
        static bool Up(int x, int y) => x > 0 && (y == 0 || y > x);
        return fewer || Up(a.DailyMin, b.DailyMin) || Up(a.WeekendMin, b.WeekendMin) || Up(a.StraightMin, b.StraightMin)
            || (a.StraightMin > 0 && b.BreakMin < a.BreakMin) || b.PauseSec < a.PauseSec || (b.Listen && !a.Listen) || !a.Easy.IsSupersetOf(b.Easy)
            || (a.QuietOn && Enumerable.Range(0, 1440).Any(m => Quiet(a, m) && !Quiet(b, m)));
    }

    static bool Quiet(Group g, int m) => g.QuietOn && g.QuietStart != g.QuietEnd &&
        (g.QuietStart < g.QuietEnd ? m >= g.QuietStart && m < g.QuietEnd : m >= g.QuietStart || m < g.QuietEnd);

    /// <summary>Whether a change has to wait until tomorrow. Null means deleting the group.</summary>
    public static bool MustWait(Group old, Group? next, long now) =>
        old.Strictness != Strictness.Gentle && now - old.CreatedAt > SetupGrace && (next == null || IsLooser(old, next));
}

using System.Globalization;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Enough;

// The same format as Devices.kt in the Android app. Change them in both places.

/// <summary>One day of limited apps and sites on one device. By uses names like "Instagram", so an app and its website add up.</summary>
public record DayUse
{
    public Dictionary<string, long> By { get; init; } = [];
    public Dictionary<int, long> Hours { get; init; } = [];
    public int Opens { get; init; }
    public int Away { get; init; }
    /// <summary>Times each was opened, with the same names. Missing from versions before 0.4.</summary>
    public Dictionary<string, int> OpenBy { get; init; } = [];
    [System.Text.Json.Serialization.JsonIgnore] public long Total => By.Values.Sum();
}

/// <summary>What one device shares with the other.</summary>
public record Device(string Name, long At, Dictionary<int, DayUse> Days)
{
    static readonly JsonSerializerOptions Json = new() { PropertyNamingPolicy = JsonNamingPolicy.CamelCase };
    record Sent(int V, string Name, long At, Dictionary<string, DayUse> Days);

    public DayUse Day(int d) => Days.GetValueOrDefault(d) ?? new();

    public string Encode() => JsonSerializer.Serialize(new Sent(1, Name, At,
        Days.ToDictionary(d => DateOnly.FromDayNumber(d.Key).ToString("yyyy-MM-dd", CultureInfo.InvariantCulture), d => d.Value)), Json);

    public static Device Decode(string text)
    {
        var s = JsonSerializer.Deserialize<Sent>(text, Json)!;
        return new(s.Name, s.At, s.Days.ToDictionary(d => DateOnly.ParseExact(d.Key, "yyyy-MM-dd", CultureInfo.InvariantCulture).DayNumber, d => d.Value));
    }
}

/// <summary>Time in one app or website on both devices, and how often it was opened on them together.</summary>
public record Both(string Name, long Phone, long Pc, int Opens = 0) { public long Total => Phone + Pc; }

/// <summary>What the cover says about today: one app, and its whole group, on both devices. OtherAt is when the phone was last heard, or null.</summary>
public record Seen(string Name, int Opens, long Ms, long GroupMs, long? OtherAt)
{
    /// <summary>Before 0.4 the time of an app was counted but not its opens.</summary>
    public string Opened => Opens > 0 ? Text.Times(Opens) : Ms > 0 ? "at least once" : "first time";
}

public record Insight(string Title, string Body);

public static class Devices
{
    public static Seen Seen(string name, Group g, DayStat s, Device? other, int day)
    {
        var there = other?.Day(day) ?? new();
        var names = g.Apps.Concat(g.Sites).Concat(s.By.Keys).Select(Catalog.Label).ToHashSet();
        return new(name,
            s.OpenBy.Where(o => Catalog.Label(o.Key) == name).Sum(o => o.Value) + there.OpenBy.GetValueOrDefault(name),
            s.By.Where(b => Catalog.Label(b.Key) == name).Sum(b => b.Value) + there.By.GetValueOrDefault(name),
            s.By.Values.Sum() + there.By.Where(b => names.Contains(b.Key)).Sum(b => b.Value), other?.At);
    }

    public static Device Mine(State s, string name, long now, int from)
    {
        var days = s.Days.Values.SelectMany(d => d.Keys).Where(d => d >= from).Distinct();
        return new(name, now, days.ToDictionary(d => d, d =>
        {
            var stats = s.Days.Values.Select(m => m.GetValueOrDefault(d)).OfType<DayStat>().ToList();
            return new DayUse
            {
                // Something in two groups is counted by both, but it was used once.
                By = stats.SelectMany(x => x.By).GroupBy(b => b.Key).Select(g => (g.Key, Ms: g.Max(b => b.Value)))
                    .GroupBy(x => Catalog.Label(x.Key)).ToDictionary(g => g.Key, g => g.Sum(x => x.Ms)),
                Hours = stats.SelectMany(x => x.Hours).GroupBy(h => h.Key).ToDictionary(g => g.Key, g => g.Sum(h => h.Value)),
                Opens = stats.Sum(x => x.Opens), Away = stats.Sum(x => x.WalkedAway),
                OpenBy = stats.SelectMany(x => x.OpenBy).GroupBy(b => b.Key).Select(g => (g.Key, N: g.Max(b => b.Value)))
                    .GroupBy(x => Catalog.Label(x.Key)).ToDictionary(g => g.Key, g => g.Sum(x => x.N)),
            };
        }));
    }

    /// <summary>One group's day on this PC, app by app.</summary>
    public static List<(string Name, long Ms, int Opens)> Apps(DayStat s) => s.By.Keys.Union(s.OpenBy.Keys).GroupBy(Catalog.Label)
        .Select(g => (Name: g.Key, Ms: g.Sum(m => s.By.GetValueOrDefault(m)), Opens: g.Sum(m => s.OpenBy.GetValueOrDefault(m))))
        .Where(x => x.Ms >= Engine.Min || x.Opens > 0).OrderByDescending(x => x.Ms).ToList();

    /// <summary>Most used first. Under a minute in all is left out, unless it was opened.</summary>
    public static List<Both> Services(Device? phone, Device? pc, int from, int to)
    {
        Dictionary<string, long> Sum(Device? d) => Enumerable.Range(from, to - from + 1).SelectMany(n => d?.Day(n).By.ToList() ?? [])
            .GroupBy(b => b.Key).ToDictionary(g => g.Key, g => g.Sum(b => b.Value));
        var (a, b) = (Sum(phone), Sum(pc));
        var opens = new[] { phone, pc }.OfType<Device>().SelectMany(d => Enumerable.Range(from, to - from + 1).SelectMany(n => d.Day(n).OpenBy))
            .GroupBy(o => o.Key).ToDictionary(g => g.Key, g => g.Sum(o => o.Value));
        return a.Keys.Union(b.Keys).Union(opens.Keys).Select(n => new Both(n, a.GetValueOrDefault(n), b.GetValueOrDefault(n), opens.GetValueOrDefault(n)))
            .Where(x => x.Total >= Engine.Min || x.Opens > 0).OrderByDescending(x => x.Total).ToList();
    }

    public static long[] Hours(Device? d, int from, int to)
    {
        var h = new long[24];
        for (var n = from; n <= to; n++) foreach (var (k, v) in d?.Day(n).Hours ?? []) h[k] += v;
        return h;
    }

    /// <summary>Change in time a day against the week before, or null with fewer than 3 full days on either side. Today is not finished, so it is left out.</summary>
    public static double? Change(IEnumerable<Device> devices, int today)
    {
        // A device that was added this week would look like an increase, so only those with history count.
        var old = devices.Where(d => d.Days.Keys.Any(k => k <= today - 10)).ToList();
        if (old.Count == 0) return null;
        var first = old.Min(d => d.Days.Keys.Min());
        double? Average(int from, int to)
        {
            var days = Enumerable.Range(from, to - from + 1).Where(d => d >= first).ToList();
            return days.Count < 3 ? null : days.Average(d => (double)old.Sum(x => x.Day(d).Total));
        }
        return Average(today - 13, today - 7) is { } before and >= Engine.Min && Average(today - 6, today - 1) is { } now ? now / before - 1 : null;
    }

    /// <summary>A few plain findings. The limits are the same as in Insights.kt.</summary>
    public static List<Insight> Find(Device? phone, Device pc, int today)
    {
        var found = new List<Insight>();
        var use = Services(phone, pc, today - 6, today);
        var sum = use.Sum(x => x.Total);
        static string Percent(double a, double b) => $"{Math.Round(100 * a / b)}%";
        if (sum >= 60 * Engine.Min)
        {
            if (use.Count >= 2 && use[0].Total >= sum / 2) found.Add(new($"{use[0].Name} is most of it", $"{Percent(use[0].Total, sum)} of your limited time. Cutting this one matters most."));
            var onPc = use.Sum(x => x.Pc);
            var most = Math.Max(onPc, sum - onPc);
            if (phone != null && onPc > 0 && most >= sum * 0.65) found.Add(new($"Most of it is on your {(onPc * 2 > sum ? "PC" : "phone")}", $"{Percent(most, sum)} of your limited time. That is the place to be stricter."));
        }
        var h = Hours(phone, today - 6, today).Zip(Hours(pc, today - 6, today), (a, b) => a + b).ToArray();
        var all = h.Sum();
        if (all >= 60 * Engine.Min)
        {
            var late = h[23] + h[..4].Sum();
            if (late >= all * 0.2) found.Add(new($"{Percent(late, all)} of it is late at night", "That is between 23:00 and 04:00. Quiet hours can protect your sleep."));
            long Three(int at) => h[at] + h[(at + 1) % 24] + h[(at + 2) % 24];
            var peak = Enumerable.Range(0, 24).MaxBy(Three);
            if (Three(peak) >= all * 0.35) found.Add(new($"Your busiest time is {peak:00}:00 to {(peak + 3) % 24:00}:00", $"{Percent(Three(peak), all)} of your limited time falls in these three hours. Plan something else for then."));
        }
        var days = Enumerable.Range(today - 6, 7).SelectMany(d => new[] { phone?.Day(d), pc.Day(d) }).OfType<DayUse>().ToList();
        var away = days.Sum(d => d.Away);
        var asked = away + days.Sum(d => d.Opens);
        if (asked >= 10 && away >= asked * 0.2) found.Add(new("The pause is working", $"You turned back {away} of {asked} times when Enough asked what you came for."));
        return found.Take(4).ToList();
    }
}

/// <summary>The locked messages between the phone and the PC. The code shown on the phone is the only key, and it is never sent.</summary>
public static class Wire
{
    public const int Port = 47823, MaxSize = 2_000_000;
    const string Letters = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    public static readonly byte[] Asking = "pc"u8.ToArray();

    /// <summary>The code without spaces and in capitals, or null when it cannot be right.</summary>
    public static string? Clean(string typed)
    {
        var c = new string(typed.ToUpperInvariant().Where(char.IsLetterOrDigit).ToArray());
        return c.Length == 12 && c.All(Letters.Contains) ? c : null;
    }

    public static byte[] Key(string code) => Rfc2898DeriveBytes.Pbkdf2(code, "enough-link-1"u8, 200_000, HashAlgorithmName.SHA256, 32);

    public static byte[] Seal(byte[] key, string text, byte[] about)
    {
        var plain = Encoding.UTF8.GetBytes(text);
        var box = new byte[12 + plain.Length + 16];
        RandomNumberGenerator.Fill(box.AsSpan(0, 12));
        using var aes = new AesGcm(key, 16);
        aes.Encrypt(box.AsSpan(0, 12), plain, box.AsSpan(12, plain.Length), box.AsSpan(12 + plain.Length), about);
        return box;
    }

    /// <summary>Throws when the key is wrong or anything was changed on the way.</summary>
    public static string Open(byte[] key, byte[] box, byte[] about)
    {
        var plain = new byte[box.Length - 28];
        using var aes = new AesGcm(key, 16);
        aes.Decrypt(box.AsSpan(0, 12), box.AsSpan(12, plain.Length), box.AsSpan(box.Length - 16), plain, about);
        return Encoding.UTF8.GetString(plain);
    }

    /// <summary>Ties an answer to its question, so an old answer cannot be used again.</summary>
    public static byte[] AnswerTo(byte[] question) => [.. "phone"u8, .. question.AsSpan(0, 12)];
}

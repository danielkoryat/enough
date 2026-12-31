using System.Globalization;
using System.IO;
using System.Text.Json;

namespace Enough;

/// <summary>A looser rule that starts later. A null Group means the group will be deleted.</summary>
public record Pending(int Day, Group? Group);

public class State
{
    public bool SetUp { get; set; }
    public long FocusUntil { get; set; }
    public List<Group> Groups { get; set; } = [];
    public Dictionary<string, Pending> Pending { get; set; } = [];
    public Dictionary<string, Live> Live { get; set; } = [];
    /// <summary>Group id, then day number.</summary>
    public Dictionary<string, Dictionary<int, DayStat>> Days { get; set; } = [];

    /// <summary>The code that links this PC and the phone, where the phone was last, and its numbers.</summary>
    public string? LinkCode { get; set; }
    public string? PhoneAddress { get; set; }
    public Device? Phone { get; set; }

    /// <summary>Until when something blocked is open because it is needed. Keys are from Catalog.Key.</summary>
    public Dictionary<string, long> OpenUntil { get; set; } = [];

    public Live LiveOf(string id) => Live.GetValueOrDefault(id) ?? new();
    public DayStat Stat(string id, int day) => Days.GetValueOrDefault(id)?.GetValueOrDefault(day) ?? new();
    public void Put(string id, int day, (Live, DayStat) v)
    {
        Live[id] = v.Item1;
        if (!Days.TryGetValue(id, out var d)) Days[id] = d = [];
        d[day] = v.Item2;
    }

    public void RollTo(int day)
    {
        foreach (var (id, p) in Pending.Where(p => p.Value.Day <= day).ToList())
        {
            var i = Groups.FindIndex(g => g.Id == id);
            if (i >= 0 && p.Group != null) Groups[i] = p.Group;
            else if (i >= 0) Groups.RemoveAt(i);
            Pending.Remove(id);
        }
    }
}

/// <summary>One JSON file on this PC. Everything takes the lock, because the guard runs on its own thread.</summary>
public class Store
{
    static readonly JsonSerializerOptions Json = new() { WriteIndented = true };
    readonly string file;
    readonly State state;

    public Store(string dir)
    {
        Directory.CreateDirectory(dir);
        file = Path.Combine(dir, "state.json");
        state = Load();
    }

    State Load()
    {
        if (!File.Exists(file)) return new();
        try { return JsonSerializer.Deserialize<State>(File.ReadAllText(file)) ?? new(); }
        catch (JsonException)
        {
            File.Copy(file, file + ".broken", true); // Keep it: it may still hold the user's rules.
            return new();
        }
    }

    public T Use<T>(Func<State, T> f) { lock (state) return f(state); }
    public void Change(Action<State> f) { lock (state) { f(state); Write(); } }
    public void Save() { lock (state) Write(); }

    void Write()
    {
        var tmp = file + ".tmp";
        File.WriteAllText(tmp, JsonSerializer.Serialize(state, Json));
        File.Move(tmp, file, true);
    }

    public static long Now => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
    public static int Today => Engine.Day(Now, TimeZoneInfo.Local);

    public static bool IsWeekend(int day)
    {
        var d = DateOnly.FromDayNumber(day).DayOfWeek;
        return RegionInfo.CurrentRegion.TwoLetterISORegionName == "IL"
            ? d is DayOfWeek.Friday or DayOfWeek.Saturday
            : d is DayOfWeek.Saturday or DayOfWeek.Sunday;
    }

    /// <summary>Saves a group, or deletes it when <paramref name="next"/> is null. Returns true if it only starts tomorrow.</summary>
    public bool SaveGroup(string id, Group? next)
    {
        var wait = false;
        Change(s =>
        {
            var i = s.Groups.FindIndex(g => g.Id == id);
            wait = i >= 0 && Engine.MustWait(s.Groups[i], next, Now);
            if (wait) s.Pending[id] = new(Today + 1, next);
            else
            {
                s.Pending.Remove(id);
                if (next == null) { if (i >= 0) s.Groups.RemoveAt(i); }
                else if (i >= 0) s.Groups[i] = next;
                else s.Groups.Add(next with { CreatedAt = Now });
            }
        });
        return wait;
    }
}

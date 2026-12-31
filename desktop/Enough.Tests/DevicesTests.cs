using Xunit;

namespace Enough.Tests;

public class DevicesTests
{
    const long M = Engine.Min;
    static Device D(params (int Day, string Name, long Min)[] use) => new("d", 1, use.GroupBy(u => u.Day).ToDictionary(g => g.Key, g => new DayUse { By = g.ToDictionary(u => u.Name, u => u.Min * M) }));

    /// <summary>The same message is in DevicesTest.kt, so both apps are proven to speak the same way.</summary>
    [Fact] public void Reads_the_shared_message()
    {
        var box = Convert.FromBase64String("AAECAwQFBgcICQoLJXK6JhzVOBJF0tPr8YGWc+3QqgfeYkJm1rFZVh54nziS8I7r+NXMHFR8U7J55Sn0u2IeA8Ey20QdbKe2ljdTjpCDVJX0g7gJL40GQaJmFuQokjZKn0/+QK2OnaUOZl1TTmPNw4U7GKJ2Xyovgx9MUmW75F+42YOftLXgHJkZFyho9gHDfd8=");
        var key = Wire.Key("ABCDEFGH2345");
        var d = Device.Decode(Wire.Open(key, box, Wire.Asking));
        var x = d.Day(new DateOnly(2026, 1, 7).DayNumber);
        Assert.Equal(("Test", 2 * M, 2 * M, 2, 1), (d.Name, x.By["Instagram"], x.Hours[8], x.Opens, x.Away));
        Assert.ThrowsAny<System.Security.Cryptography.CryptographicException>(() => Wire.Open(Wire.Key("ABCDEFGH2346"), box, Wire.Asking));
        Assert.ThrowsAny<System.Security.Cryptography.CryptographicException>(() => Wire.Open(key, box, Wire.AnswerTo(box)));
        Assert.Equal(d.Encode(), Device.Decode(Wire.Open(key, Wire.Seal(key, d.Encode(), Wire.Asking), Wire.Asking)).Encode());
    }

    [Fact] public void Codes_can_be_typed_loosely()
    {
        Assert.Equal("ABCDEFGH2345", Wire.Clean(" abcd efgh-2345 "));
        Assert.Null(Wire.Clean("ABCDEFGH234"));
        Assert.Null(Wire.Clean("ABCDEFGH2340"));
    }

    [Fact] public void App_and_website_add_up_and_two_groups_do_not_count_twice()
    {
        var s = new State();
        s.Put("a", 9, (new(), new DayStat().Plus("linkedin", 8, 3 * M).Plus("linkedin.com", 8, 2 * M)));
        s.Put("b", 9, (new(), new DayStat().Plus("linkedin.com", 8, 2 * M)));
        Assert.Equal(5 * M, Devices.Mine(s, "pc", 1, 0).Day(9).By["LinkedIn"]);
        Assert.Empty(Devices.Mine(s, "pc", 1, 10).Days);
    }

    [Fact] public void Each_app_or_site_has_its_own_count_of_opens()
    {
        var v = new Visits();
        Assert.Equal([true, false, false, true], new long[] { 0, 1000, 60_000, 120_000 }.Select(t => v.Starts("a", t)));
        Assert.True(v.Starts("b", 120_500));
        var stat = new DayStat { By = new() { ["linkedin"] = 3 * M } }.Opened("linkedin").Opened("linkedin").Opened("linkedin.com").Opened("x.com");
        Assert.Equal([("LinkedIn", 3 * M, 3), ("X", 0, 1)], Devices.Apps(stat));
        var s = new State();
        s.Put("a", 9, (new(), stat));
        s.Put("b", 9, (new(), new DayStat().Opened("x.com")));
        var pc = Device.Decode(Devices.Mine(s, "pc", 1, 0).Encode());
        var phone = new Device("p", 1, new() { [8] = new() { OpenBy = new() { ["X"] = 4 } } });
        Assert.Equal([new Both("LinkedIn", 0, 3 * M, 3), new Both("X", 0, 0, 5)], Devices.Services(phone, pc, 3, 9));
    }

    [Fact] public void The_cover_adds_both_devices()
    {
        var words = new List<string>();
        var ui = new Thread(() =>
        {
            void Read(object o) { if (o is System.Windows.Controls.TextBlock t) words.Add(t.Text); if (o is System.Windows.DependencyObject d) foreach (var c in System.Windows.LogicalTreeHelper.GetChildren(d)) Read(c); }
            var stat = new DayStat { Opens = 9, UsedMs = 5 * M }.Opened("instagram").Opened("instagram.com").Opened("facebook.com");
            var g = new Group { Name = "Social", DailyMin = 20, WeekendMin = 20, Sites = ["instagram.com", "x.com", "linkedin.com", "facebook.com"] };
            stat = stat with { By = new() { ["instagram.com"] = 5 * M } };
            var phone = new Device("p", Store.Now, new() { [9] = new() { By = new() { ["Instagram"] = 2 * M, ["LinkedIn"] = 4 * M, ["YouTube"] = 50 * M }, OpenBy = new() { ["Instagram"] = 3 } } });
            foreach (var label in new[] { "Instagram", "X", "LinkedIn" })
            {
                Verdict v = label == "X" ? new Verdict.Blocked(Reason.Break, Store.Now + M) : new Verdict.Pause(6);
                var c = new Cover(0, true, g, label, v, stat, false, false, () => Devices.Seen(label, g, stat, phone, 9));
                Read(c); c.Close();
            }
        });
        ui.SetApartmentState(ApartmentState.STA); ui.Start(); ui.Join();
        string After(string what) => words[words.IndexOf(what) - 1]; // The value is docked first.
        Assert.Equal(("5 times", "7 min", "11 min"), (After("Instagram opened"), After("Time on Instagram"), After("Time on all Social")));
        Assert.Equal(("first time", "at least once"), (After("X opened"), After("LinkedIn opened")));
        Assert.Contains("15 min left for Social on this PC", words);
    }

    [Fact] public void Services_join_both_devices()
    {
        var r = Devices.Services(D((9, "X", 5), (9, "YouTube", 7)), D((9, "X", 6), (2, "Reddit", 50)), 3, 9);
        Assert.Equal([new Both("X", 5 * M, 6 * M), new Both("YouTube", 7 * M, 0)], r);
    }

    [Fact] public void Change_needs_two_weeks_and_ignores_a_device_that_is_new()
    {
        var old = D([.. Enumerable.Range(87, 7).Select(d => (d, "X", 20L)), .. Enumerable.Range(94, 6).Select(d => (d, "X", 10L))]);
        Assert.Equal(-0.5, Devices.Change([old, D((99, "X", 500))], 100)!.Value, 3);
        Assert.Null(Devices.Change([D((99, "X", 5))], 100));
        Assert.Null(Devices.Change([], 100));
    }

    [Fact] public void Findings_need_enough_time()
    {
        Assert.Empty(Devices.Find(null, D((100, "X", 30)), 100));
        Assert.Equal(["X is most of it", "Most of it is on your phone"], Devices.Find(D((100, "X", 90)), D((100, "YouTube", 20)), 100).Select(i => i.Title));
    }
}

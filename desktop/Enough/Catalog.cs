using System.Text.RegularExpressions;

namespace Enough;

public record Known(string Name, string[] Apps, string[] Sites, bool Video = false);
public record Feed(string Key, string Name, string Site, Regex Path);

public static partial class Catalog
{
    public static readonly Known[] Services =
    [
        new("Facebook", ["facebook"], ["facebook.com", "fb.watch"]),
        new("Instagram", ["instagram"], ["instagram.com"]),
        new("LinkedIn", ["linkedin"], ["linkedin.com"]),
        new("X", ["x", "twitter"], ["x.com", "twitter.com"]),
        new("TikTok", ["tiktok"], ["tiktok.com"], true),
        new("YouTube", [], ["youtube.com"], true),
        new("Netflix", ["netflix"], ["netflix.com"], true),
        new("Twitch", ["twitch"], ["twitch.tv"], true),
        new("Reddit", ["reddit"], ["reddit.com"]),
        new("Threads", [], ["threads.net", "threads.com"]),
        new("Pinterest", ["pinterest"], ["pinterest.com"]),
        new("Snapchat", ["snapchat"], ["snapchat.com"]),
        new("Discord", ["discord"], ["discord.com"]),
    ];

    /// <summary>Endless video feeds that can be limited while the rest of the site stays open.</summary>
    public static readonly Feed[] Feeds =
    [
        new("feed:youtube", "YouTube Shorts", "youtube.com", Shorts()),
        new("feed:instagram", "Instagram Reels", "instagram.com", Reels()),
        new("feed:facebook", "Facebook Reels", "facebook.com", Reels()),
    ];

    /// <summary>Browsers whose address bar can be read.</summary>
    public static readonly HashSet<string> Browsers = ["chrome", "msedge", "brave", "firefox"];

    /// <summary>Programs that must never be covered.</summary>
    public static readonly HashSet<string> OffLimits =
        ["enough", "explorer", "taskmgr", "systemsettings", "lockapp", "logonui", "searchhost", "startmenuexperiencehost", "shellexperiencehost", "textinputhost", "applicationframehost"];

    [GeneratedRegex(@"youtube\.com/watch\?(?:.*&)?v=([\w-]+)")] private static partial Regex Video();
    [GeneratedRegex("(^|/)reels?(/|$)")] private static partial Regex Reels();
    [GeneratedRegex("(^|/)shorts(/|$)")] private static partial Regex Shorts();
    [GeneratedRegex(@"^[^\s.]+(\.[^\s.]+)+$")] private static partial Regex HostShape();

    /// <summary>Host from address-bar text, or null when the text is a search or a hint.</summary>
    public static string? Host(string? text)
    {
        if (text == null) return null;
        var s = text.Trim().ToLowerInvariant();
        var scheme = s.IndexOf("://", StringComparison.Ordinal);
        if (scheme >= 0) s = s[(scheme + 3)..];
        s = s.Split('/', '?', '#')[0];
        s = s[(s.LastIndexOf('@') + 1)..].Split(':')[0];
        return HostShape().IsMatch(s) ? s : null;
    }

    /// <summary>The entry of <paramref name="sites"/> that covers this address, if any.</summary>
    public static string? Match(string? url, IEnumerable<string> sites)
    {
        if (Host(url) is not { } host) return null;
        bool On(string site) => host == site || host.EndsWith("." + site);
        var low = url!.Trim().ToLowerInvariant();
        var path = low[(low.IndexOf(host, StringComparison.Ordinal) + host.Length)..].Split('?', '#')[0];
        return sites.FirstOrDefault(s => Feeds.FirstOrDefault(f => f.Key == s) is { } f ? On(f.Site) && f.Path.IsMatch(path) : On(s));
    }

    /// <summary>What is open: the video id on YouTube, so a jump inside a video is still the same video. Otherwise the address.</summary>
    public static string Page(string url) => Video().Match(url) is { Success: true } m ? m.Groups[1].Value : url;

    static readonly string[] scrolls = ["Facebook", "Instagram", "LinkedIn", "X", "TikTok", "Reddit", "Threads", "Pinterest", "Snapchat"];

    /// <summary>Places made for scrolling. Their clips have sound too, but that is not listening, so limits never wait there.</summary>
    public static bool IsScrolling(string member) =>
        member.StartsWith("feed:") || Services.Any(k => scrolls.Contains(k.Name) && (k.Sites.Contains(member) || k.Apps.Contains(member)));

    public static bool InFeed(string? url) => Match(url, Feeds.Select(f => f.Key)) != null;

    /// <summary>The same for an app and its website: the service's name, or the app or site itself when it is not a known service.</summary>
    public static string Key(string member) => Services.FirstOrDefault(k => k.Sites.Contains(member) || k.Apps.Contains(member))?.Name ?? member;

    public static string Label(string member) =>
        Feeds.FirstOrDefault(f => f.Key == member)?.Name
        ?? Services.FirstOrDefault(k => k.Sites.Contains(member) || k.Apps.Contains(member))?.Name
        ?? (member.Contains('.') ? member : char.ToUpper(member[0]) + member[1..]);
}

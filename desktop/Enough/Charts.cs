using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;

namespace Enough;

static class Charts
{
    /// <summary>The PC part. Checked with the green for colour blindness, on both backgrounds.</summary>
    static readonly Brush Violet = new SolidColorBrush(Color.FromRgb(0x8B, 0x74, 0xE8));

    public record Bar(string Name, string Top, long Phone, long Pc, string Tip);

    static Border Box(double height, Brush fill, CornerRadius round) => new() { Height = height, Background = fill, CornerRadius = round };

    static Border Faint(double height, double round) => Box(height, new SolidColorBrush(Color.FromArgb(0x48, 0x80, 0x80, 0x80)), new(round));

    /// <summary>One bar each: the PC part stands on the phone part, with a small gap between them.</summary>
    public static Grid Bars(List<Bar> bars, double height, double width, long atLeast, int picked = -1, Action<int>? pick = null)
    {
        var grid = new Grid { Margin = new(0, 14, 0, 0) };
        var most = Math.Max(atLeast, bars.Max(b => b.Phone + b.Pc));
        foreach (var b in bars)
        {
            var i = grid.ColumnDefinitions.Count;
            var stack = new StackPanel { MaxWidth = width, VerticalAlignment = VerticalAlignment.Bottom, Margin = new(1, 4, 1, 4) };
            double Tall(long ms) => Math.Max(2, height * ms / most);
            bool pc = b.Pc >= Engine.Min, phone = b.Phone >= Engine.Min;
            if (pc) stack.Children.Add(Box(Tall(b.Pc), Violet, new(4, 4, 0, 0)));
            if (pc && phone) stack.Children.Add(new Border { Height = 2 });
            if (phone) stack.Children.Add(Box(Tall(b.Phone), Ui.Green, pc ? new(0) : new(4, 4, 0, 0)));
            if (!pc && !phone) stack.Children.Add(Faint(2, 0));
            stack.Width = double.NaN;

            var col = new DockPanel { Height = height + (b.Top != "" ? 60 : 32), Background = Brushes.Transparent, LastChildFill = true };
            // Hour names are wider than their bars, so they may run over the next ones.
            var name = new Canvas { Height = 18 };
            var text = Ui.Words(b.Name, 13, soft: true); text.TextWrapping = TextWrapping.NoWrap;
            if (pick == null) name.Children.Add(text);
            FrameworkElement foot = pick == null ? name : text;
            foot.HorizontalAlignment = pick == null ? HorizontalAlignment.Stretch : HorizontalAlignment.Center;
            DockPanel.SetDock(foot, Dock.Bottom);
            col.Children.Add(foot);
            var middle = new StackPanel { VerticalAlignment = VerticalAlignment.Bottom };
            if (b.Top != "") { var t = Ui.Words(b.Top, 13, i == picked); t.HorizontalAlignment = HorizontalAlignment.Center; middle.Children.Add(t); }
            if (pick != null) stack.Width = width;
            middle.Children.Add(stack);
            col.Children.Add(middle);

            var hit = new Border { Child = col, CornerRadius = new(8), Padding = new(0, 4, 0, 6), Background = Brushes.Transparent, ToolTip = b.Tip };
            ToolTipService.SetInitialShowDelay(hit, 100);
            if (i == picked) hit.SetResourceReference(Border.BackgroundProperty, "ControlFillColorSecondaryBrush");
            if (pick != null)
            {
                hit.Cursor = Cursors.Hand; hit.Focusable = true;
                System.Windows.Automation.AutomationProperties.SetName(hit, b.Tip);
                hit.MouseLeftButtonUp += (_, _) => pick(i);
                hit.KeyDown += (_, e) => { if (e.Key is Key.Enter or Key.Space) pick(i); };
            }
            Grid.SetColumn(hit, i);
            grid.ColumnDefinitions.Add(new());
            grid.Children.Add(hit);
        }
        return grid;
    }

    public static StackPanel Legend()
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, Margin = new(0, 8, 0, 0) };
        foreach (var (fill, name) in new[] { (Ui.Green, "Phone"), (Violet, "PC") })
        {
            row.Children.Add(new Border { Width = 11, Height = 11, CornerRadius = new(3), Background = fill, Margin = new(0, 1, 7, 0) });
            var t = Ui.Words(name, soft: true); t.Margin = new(0, 0, 18, 0);
            row.Children.Add(t);
        }
        return row;
    }

    /// <summary>How much of a limit is used, from 0 to 1.</summary>
    public static Grid Meter(double part) => Part([(Math.Clamp(part, 0, 1), Ui.Green)], 8, new(0, 0, 0, 8), true);

    public static StackPanel Service(Both u, long most, bool both)
    {
        var p = new StackPanel { Margin = new(0, 12, 0, 0) };
        var time = Ui.Words(Text.Time(u.Total), 15, true);
        p.Children.Add(Ui.Gap(Ui.Row(Ui.Words(u.Name, 15), time), 0, 4));
        p.Children.Add(Part([(u.Phone / (double)most, Ui.Green), (u.Pc / (double)most, Violet)], 9, new(0, 0, 0, 4), false));
        var where = !both || u.Total < Engine.Min ? "" : u.Pc < Engine.Min ? "phone only" : u.Phone < Engine.Min ? "PC only" : $"phone {Text.Time(u.Phone)}, PC {Text.Time(u.Pc)}";
        var words = string.Join(" · ", new[] { u.Opens > 0 ? $"opened {Text.Times(u.Opens)}" : "", where }.Where(w => w != ""));
        if (words != "") p.Children.Add(Ui.Words(char.ToUpper(words[0]) + words[1..], 13, soft: true));
        return p;
    }

    static Grid Part((double Part, Brush Fill)[] parts, double height, Thickness margin, bool track)
    {
        var g = new Grid { Height = height, Margin = margin };
        if (track) { var f = Faint(height, height / 2); Grid.SetColumnSpan(f, 9); g.Children.Add(f); }
        foreach (var (x, fill) in parts.Where(p => p.Part > 0))
        {
            var b = Box(height, fill, new(track ? height / 2 : 3));
            if (!track) b.Margin = new(0, 0, 2, 0);
            Grid.SetColumn(b, g.ColumnDefinitions.Count);
            g.ColumnDefinitions.Add(new() { Width = new(x, GridUnitType.Star) });
            g.Children.Add(b);
        }
        g.ColumnDefinitions.Add(new() { Width = new(Math.Max(0, 1 - parts.Sum(p => p.Part)), GridUnitType.Star) });
        return g;
    }
}

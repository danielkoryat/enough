using System.Diagnostics;
using System.Runtime.InteropServices;

namespace Enough;

/// <summary>Tells whether a program is making sound right now, using the Windows volume mixer.</summary>
public static class Sound
{
    static readonly Dictionary<string, (bool On, long At)> last = [];

    /// <param name="program">Program name in lower case. Null means any browser.</param>
    public static bool From(string? program)
    {
        var key = program ?? "";
        var now = Environment.TickCount64;
        if (last.TryGetValue(key, out var l) && now - l.At < 1000) return l.On;
        var on = false;
        try { on = Ask(n => program == null ? Catalog.Browsers.Contains(n) : n == program); }
        catch (COMException) { } // No sound device.
        last[key] = (on, now);
        return on;
    }

    static bool Ask(Func<string, bool> wanted)
    {
        var devices = (IMMDeviceEnumerator)new MMDeviceEnumerator();
        devices.EnumAudioEndpoints(0, 1, out var list);
        list.GetCount(out var count);
        for (uint d = 0; d < count; d++)
        {
            list.Item(d, out var device);
            var id = typeof(IAudioSessionManager2).GUID;
            if (device.Activate(ref id, 23, 0, out var o) != 0) continue;
            ((IAudioSessionManager2)o).GetSessionEnumerator(out var sessions);
            sessions.GetCount(out var n);
            for (var i = 0; i < n; i++)
            {
                sessions.GetSession(i, out var s);
                s.GetState(out var state);
                if (state != 1) continue; // 1 = playing
                s.GetProcessId(out var pid);
                try { using var p = Process.GetProcessById((int)pid); if (wanted(p.ProcessName.ToLowerInvariant())) return true; }
                catch (Exception e) when (e is ArgumentException or InvalidOperationException) { }
            }
        }
        return false;
    }

    [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")] class MMDeviceEnumerator;

    [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMMDeviceEnumerator { void EnumAudioEndpoints(int flow, int mask, out IMMDeviceCollection list); }

    [ComImport, Guid("0BD7A1BE-7A1A-44DB-8397-CC5392387B5E"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMMDeviceCollection { void GetCount(out uint n); void Item(uint i, out IMMDevice d); }

    [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMMDevice { [PreserveSig] int Activate(ref Guid id, int context, nint p, [MarshalAs(UnmanagedType.IUnknown)] out object o); }

    [ComImport, Guid("77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IAudioSessionManager2 { void Skip1(); void Skip2(); void GetSessionEnumerator(out IAudioSessionEnumerator e); }

    [ComImport, Guid("E2F5BB11-0570-40CA-ACDD-3AA01277DEE8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IAudioSessionEnumerator { void GetCount(out int n); void GetSession(int i, out IAudioSessionControl2 s); }

    // Methods must stay in this order. Skipped ones are not used here.
    [ComImport, Guid("BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IAudioSessionControl2
    {
        void GetState(out int state);
        void S1(); void S2(); void S3(); void S4(); void S5(); void S6(); void S7(); void S8(); void S9(); void S10();
        void GetProcessId(out uint pid);
    }
}

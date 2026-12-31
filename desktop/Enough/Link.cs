using System.Buffers.Binary;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace Enough;

public enum LinkResult { Ok, NotFound, Refused }

/// <summary>Swaps the last month of totals with the linked phone, once a minute and whenever something is opened here, over the home network only.</summary>
public class Link(Store store)
{
    readonly SemaphoreSlim one = new(1);
    (string Code, byte[] Key)? key;
    DateTime searched;
    readonly SemaphoreSlim soon = new(0, 1);

    /// <summary>Swap now and not only at the next minute, because something was just opened.</summary>
    public void Hurry() { try { soon.Release(); } catch (SemaphoreFullException) { } }

    public void Start() => Task.Run(async () =>
    {
        while (true)
        {
            try { if (store.Use(s => s.LinkCode) is { } code) await Swap(code, null, false); }
            catch (Exception e) { Log.Write(e); }
            await soon.WaitAsync(TimeSpan.FromMinutes(1));
        }
    });

    /// <summary>Tries a code typed by the user, and keeps it only if the phone answers.</summary>
    public Task<LinkResult> Try(string code, string? address) => Task.Run(() => Swap(code, address, true));

    async Task<LinkResult> Swap(string code, string? address, bool first)
    {
        await one.WaitAsync();
        try
        {
            if (key?.Code != code) key = (code, Wire.Key(code));
            var refused = false;
            async Task<bool> Ask(string to)
            {
                try
                {
                    var phone = await Exchange(to, key!.Value.Key);
                    store.Change(s =>
                    {
                        if (!first && s.LinkCode != code) return; // The link was removed meanwhile.
                        (s.LinkCode, s.PhoneAddress, s.Phone) = (code, to, phone);
                    });
                    return true;
                }
                catch (Exception e) when (e is EndOfStreamException or System.Security.Cryptography.CryptographicException) { refused = true; return false; }
                catch (Exception e) when (e is IOException or SocketException or OperationCanceledException) { return false; }
            }
            var last = address ?? store.Use(s => s.PhoneAddress);
            if (last != null && await Ask(last)) return LinkResult.Ok;
            // The phone sleeps or is away most of the time, so do not search every minute.
            if (address == null && (first || DateTime.UtcNow - searched > TimeSpan.FromMinutes(5)))
            {
                searched = DateTime.UtcNow;
                foreach (var a in await Search()) if (a != last && await Ask(a)) return LinkResult.Ok;
            }
            return refused ? LinkResult.Refused : LinkResult.NotFound;
        }
        finally { one.Release(); }
    }

    async Task<Device> Exchange(string address, byte[] k)
    {
        using var stop = new CancellationTokenSource(TimeSpan.FromSeconds(6));
        using var tcp = new TcpClient(AddressFamily.InterNetwork);
        await tcp.ConnectAsync(IPAddress.Parse(address), Wire.Port, stop.Token);
        var net = tcp.GetStream();
        var box = Wire.Seal(k, store.Use(s => Mine(s).Encode()), Wire.Asking);
        var size = new byte[4];
        BinaryPrimitives.WriteInt32BigEndian(size, box.Length);
        await net.WriteAsync(size, stop.Token);
        await net.WriteAsync(box, stop.Token);
        await net.ReadExactlyAsync(size, stop.Token);
        var n = BinaryPrimitives.ReadInt32BigEndian(size);
        if (n is < 28 or > Wire.MaxSize) throw new EndOfStreamException();
        var back = new byte[n];
        await net.ReadExactlyAsync(back, stop.Token);
        return Device.Decode(Wire.Open(k, back, Wire.AnswerTo(box)));
    }

    public static Device Mine(State s) => Devices.Mine(s, Environment.MachineName, Store.Now, Store.Today - 29);

    /// <summary>
    /// Asks the home network who offers "_enough._tcp" (multicast DNS) and returns who answered. The answer itself is not
    /// trusted or read: only a phone that knows the code can reply later.
    /// </summary>
    static async Task<List<string>> Search()
    {
        byte[] ask = [0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 7, .. "_enough"u8, 4, .. "_tcp"u8, 5, .. "local"u8, 0, 0, 12, 0x80, 1];
        var mine = NetworkInterface.GetAllNetworkInterfaces().Where(i => i.OperationalStatus == OperationalStatus.Up && i.NetworkInterfaceType != NetworkInterfaceType.Loopback)
            .SelectMany(i => i.GetIPProperties().UnicastAddresses).Select(a => a.Address).Where(a => a.AddressFamily == AddressFamily.InterNetwork).ToList();
        var found = await Task.WhenAll(mine.Select(async from =>
        {
            var hits = new List<string>();
            try
            {
                using var udp = new UdpClient(new IPEndPoint(from, 0));
                using var stop = new CancellationTokenSource(TimeSpan.FromSeconds(3));
                await udp.SendAsync(ask, new IPEndPoint(IPAddress.Parse("224.0.0.251"), 5353), stop.Token);
                while (true)
                {
                    var r = await udp.ReceiveAsync(stop.Token);
                    if (r.Buffer.AsSpan().IndexOf("_enough"u8) >= 0) hits.Add(r.RemoteEndPoint.Address.ToString());
                }
            }
            catch (Exception e) when (e is SocketException or OperationCanceledException) { }
            return hits;
        }));
        return found.SelectMany(x => x).Distinct().Take(8).ToList();
    }
}

package com.dk.enough

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Waits for the linked PC on the home network and swaps the last month of totals with it. The phone never connects to
 * anything itself, and nothing listens until the user links a PC.
 */
object Link {
    private val main = Handler(Looper.getMainLooper())
    private var server: ServerSocket? = null
    private var announced: NsdManager.RegistrationListener? = null

    /** Starts or stops to match the state. Call on the main thread. */
    @Synchronized
    fun follow(c: Context) {
        val app = c.applicationContext
        val code = Store.now.linkCode
        if (code == null) {
            server?.close(); server = null
            announced?.let { l -> runCatching { app.getSystemService(NsdManager::class.java).unregisterService(l) } }; announced = null
            return
        }
        if (server != null) return
        val s = ServerSocket()
        try {
            s.reuseAddress = true
            s.bind(InetSocketAddress(Wire.PORT))
        } catch (e: Exception) {
            Log.e("Enough", "cannot wait for the PC", e)
            s.close()
            main.postDelayed({ follow(app) }, 60_000)
            return
        }
        server = s
        thread(name = "link", isDaemon = true) {
            val key = Wire.key(code)
            while (!s.isClosed) {
                val pc = runCatching { s.accept() }.getOrNull() ?: continue
                runCatching { pc.use { answer(app, it, key) } }.onFailure { Log.w("Enough", "link: ${it.javaClass.simpleName}") }
            }
        }
        // Lets the PC find the phone again when its address changes.
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo?) {}
            override fun onServiceUnregistered(i: NsdServiceInfo?) {}
            override fun onRegistrationFailed(i: NsdServiceInfo?, e: Int) { Log.w("Enough", "announcing failed: $e") }
            override fun onUnregistrationFailed(i: NsdServiceInfo?, e: Int) {}
        }
        announced = listener
        app.getSystemService(NsdManager::class.java).registerService(
            NsdServiceInfo().apply { serviceName = "Enough"; serviceType = "_enough._tcp"; port = Wire.PORT }, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    private fun answer(c: Context, pc: Socket, key: ByteArray) {
        if (!pc.inetAddress.isSiteLocalAddress && !pc.inetAddress.isLoopbackAddress) return
        pc.soTimeout = 5000
        val input = DataInputStream(pc.getInputStream())
        val size = input.readInt()
        if (size !in 28..Wire.MAX) return
        val box = ByteArray(size).also(input::readFully)
        val other = Device.decode(JSONObject(Wire.open(key, box, Wire.asking)))
        val job = FutureTask(Callable {
            val now = System.currentTimeMillis()
            val old = Store.now.other
            // An older message sent again must not replace newer numbers.
            if (old == null || other.at > old.at || old.at > now + 5 * MIN) Store.update { if (it.linkCode == null) it else it.copy(other = other) }
            mine(c, Store.now, now)
        })
        main.post(job)
        val out = Wire.seal(key, job.get(5, TimeUnit.SECONDS).encode().toString(), Wire.answerTo(box))
        DataOutputStream(pc.getOutputStream()).run { writeInt(out.size); write(out); flush() }
    }

    fun mine(c: Context, s: State, now: Long = System.currentTimeMillis()) =
        Devices.mine(s, Settings.Global.getString(c.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL, now, Store.today() - 29) { Catalog.service(c, it) }

    /** This phone's address on the home network, for when the PC cannot find it by itself. */
    fun address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && it.name.startsWith("wlan") }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()
}

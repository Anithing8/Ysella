package app.ysella.chat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The phone's position, used only when you ask about weather, places nearby or where you are. Nothing is stored. */
object Geo {
    @Volatile private var cached: Location? = null

    fun allowed(c: Context): Boolean =
        c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** The best position we can get right now, or null when it is not allowed, switched off or unavailable. */
    fun current(c: Context): Location? {
        if (!allowed(c)) return null
        val now = System.currentTimeMillis()
        val old = cached
        if (old != null && now - old.time < 120_000) return old
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        var best: Location? = null
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            try {
                val l = lm.getLastKnownLocation(p)
                val b = best
                if (l != null && (b == null || l.time > b.time)) best = l
            } catch (_: Throwable) {}
        }
        // the last known position can be hours old; ask for a fresh one when it is
        val b0 = best
        if ((b0 == null || now - b0.time > 600_000) && Build.VERSION.SDK_INT >= 30) {
            try {
                val provider = when {
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                    lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                    else -> null
                }
                if (provider != null) {
                    val latch = CountDownLatch(1)
                    var fresh: Location? = null
                    lm.getCurrentLocation(provider, null, c.mainExecutor) { l -> fresh = l; latch.countDown() }
                    latch.await(6, TimeUnit.SECONDS)
                    val f = fresh
                    if (f != null) best = f
                }
            } catch (_: Throwable) {}
        }
        val r = best
        if (r != null) cached = r
        return r
    }
}

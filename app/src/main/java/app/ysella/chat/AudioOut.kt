package app.ysella.chat

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/**
 * Where Ysella's voice comes out: the phone speaker or a connected headset.
 * Until you choose by hand Android decides (it prefers a connected headset), so nothing changes by default.
 */
object AudioOut {
    @Volatile var forced = false

    /** Voice-call routing follows the chosen device. Normal media routing is kept until a choice is made. */
    fun usage(): Int = if (forced) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA

    private fun am(c: Context) = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun isHeadset(t: Int): Boolean = when (t) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET -> true
        else -> Build.VERSION.SDK_INT >= 31 && (t == AudioDeviceInfo.TYPE_BLE_HEADSET || t == AudioDeviceInfo.TYPE_BLE_SPEAKER)
    }

    private fun isBluetooth(t: Int): Boolean = t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
        (Build.VERSION.SDK_INT >= 31 && (t == AudioDeviceInfo.TYPE_BLE_HEADSET || t == AudioDeviceInfo.TYPE_BLE_SPEAKER))

    /** Headsets that can be chosen, one per name (a headset often shows up twice, for music and for calls). */
    private fun headsets(c: Context): List<AudioDeviceInfo> {
        val seen = HashSet<String>()
        return am(c).getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { isHeadset(it.type) }
            .sortedBy { if (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) 0 else 1 }
            .filter { seen.add(name(it)) }
    }

    private fun name(d: AudioDeviceInfo): String {
        val n = try { d.productName?.toString()?.trim() ?: "" } catch (_: Throwable) { "" }
        if (n.isNotEmpty() && !n.equals(Build.MODEL, true)) return n
        return if (isBluetooth(d.type)) "Bluetooth headset" else "Headphones"
    }

    @Volatile private var chosenName = ""

    /** {"items":[{"id":-1,"name":"Speaker","bt":false},...],"cur":id} */
    fun list(c: Context): String {
        val items = JSONArray().put(JSONObject().put("id", -1).put("name", "Speaker").put("bt", false))
        val hs = try { headsets(c) } catch (_: Throwable) { emptyList() }
        hs.forEach { items.put(JSONObject().put("id", it.id).put("name", name(it)).put("bt", isBluetooth(it.type))) }
        val cur = when {
            forced && chosenName == "Speaker" -> -1
            forced -> hs.firstOrNull { name(it) == chosenName }?.id ?: -1
            hs.isNotEmpty() -> hs[0].id     // automatic: Android sends sound to a connected headset
            else -> -1
        }
        return JSONObject().put("items", items).put("cur", cur).toString()
    }

    /** id -1 = speaker. Returns true when the route was applied. */
    @Suppress("DEPRECATION")
    fun set(c: Context, id: Int): Boolean {
        val a = am(c)
        return try {
            val hs = headsets(c)
            val dev = if (id == -1) null else hs.firstOrNull { it.id == id } ?: return false
            chosenName = dev?.let { name(it) } ?: "Speaker"
            forced = true
            a.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= 31) {
                if (dev == null) {
                    val sp = a.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    if (sp != null) a.setCommunicationDevice(sp) else a.clearCommunicationDevice()
                } else {
                    // the call-side twin of the chosen headset carries the sound
                    val twin = a.availableCommunicationDevices.firstOrNull { it.address == dev.address && it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                        ?: a.availableCommunicationDevices.firstOrNull { name(it) == name(dev) }
                    if (twin != null) a.setCommunicationDevice(twin) else a.clearCommunicationDevice()
                }
            } else {
                if (dev == null) { a.stopBluetoothSco(); a.isBluetoothScoOn = false; a.isSpeakerphoneOn = true }
                else if (isBluetooth(dev.type)) { a.isSpeakerphoneOn = false; a.startBluetoothSco(); a.isBluetoothScoOn = true }
                else { a.stopBluetoothSco(); a.isBluetoothScoOn = false; a.isSpeakerphoneOn = false }
            }
            true
        } catch (_: Throwable) { false }
    }

    /** Back to Android's own choice. Called when the voice sheet closes. */
    @Suppress("DEPRECATION")
    fun reset(c: Context) {
        if (!forced) return
        forced = false; chosenName = ""
        try {
            val a = am(c)
            if (Build.VERSION.SDK_INT >= 31) a.clearCommunicationDevice()
            else { a.stopBluetoothSco(); a.isBluetoothScoOn = false; a.isSpeakerphoneOn = false }
            a.mode = AudioManager.MODE_NORMAL
        } catch (_: Throwable) {}
    }
}

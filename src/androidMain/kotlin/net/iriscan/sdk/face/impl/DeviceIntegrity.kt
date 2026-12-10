package net.iriscan.sdk.face.impl

import android.os.Build
import android.os.Debug
import net.iriscan.sdk.face.CaptureIntegritySignals
import java.io.File

/**
 * Heuristic signs of an emulator, root, a hooking framework or a debugger. Each can be hidden by a determined
 * attacker (Magisk DenyList, renamed Frida gadgets); they catch the common tools, not all of them.
 */
internal actual fun deviceIntegritySignals(): Set<String> {
    val found = LinkedHashSet<String>()
    if (isEmulator()) found += CaptureIntegritySignals.EMULATOR
    if (isRooted()) found += CaptureIntegritySignals.ROOT
    if (hasHookFramework()) found += CaptureIntegritySignals.HOOK
    if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) found += CaptureIntegritySignals.DEBUGGER
    return found
}

private fun isEmulator(): Boolean {
    val fingerprint = Build.FINGERPRINT.lowercase()
    val product = Build.PRODUCT.lowercase()
    val hardware = Build.HARDWARE.lowercase()
    return fingerprint.startsWith("generic") || fingerprint.contains("emulator") ||
        fingerprint.contains("sdk_gphone") || Build.MODEL.contains("Android SDK built for") ||
        hardware == "goldfish" || hardware == "ranchu" || product.startsWith("sdk_") ||
        product.contains("emulator") || Build.MANUFACTURER.contains("Genymotion")
}

private val SU_PATHS = listOf(
    "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/data/local/su", "/data/local/bin/su",
    "/data/local/xbin/su", "/system/app/Superuser.apk", "/data/adb/magisk",
)

private fun isRooted(): Boolean =
    Build.TAGS?.contains("test-keys") == true || SU_PATHS.any { runCatching { File(it).exists() }.getOrDefault(false) }

private val HOOK_LIBRARIES = listOf("frida", "gadget", "xposed", "lsposed", "edxposed", "substrate")

private fun hasHookFramework(): Boolean {
    val maps = runCatching { File("/proc/self/maps").readText().lowercase() }.getOrDefault("")
    if (HOOK_LIBRARIES.any { maps.contains(it) }) return true
    return runCatching { Class.forName("de.robv.android.xposed.XposedBridge"); true }.getOrDefault(false)
}

package net.iriscan.sdk.face.impl

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import net.iriscan.sdk.face.CaptureIntegritySignals
import platform.Foundation.NSFileManager
import platform.Foundation.NSProcessInfo
import platform.darwin._dyld_get_image_name
import platform.darwin._dyld_image_count

private val JAILBREAK_PATHS = listOf(
    "/Applications/Cydia.app", "/Applications/Sileo.app", "/Applications/Zebra.app", "/usr/sbin/sshd",
    "/etc/apt", "/private/var/lib/apt", "/var/jb", "/Library/MobileSubstrate/MobileSubstrate.dylib",
)

private val HOOK_LIBRARIES = listOf("frida", "substrate", "substitute", "libhooker", "cynject", "sslkillswitch")

/**
 * Heuristic signs of a simulator, a jailbreak or a hooking framework. Each can be hidden by a determined attacker
 * (rootless jailbreaks, renamed libraries); they catch the common tools, not all of them.
 */
@OptIn(ExperimentalForeignApi::class)
internal actual fun deviceIntegritySignals(): Set<String> {
    val found = LinkedHashSet<String>()
    val environment = NSProcessInfo.processInfo.environment
    if (environment["SIMULATOR_DEVICE_NAME"] != null || environment["SIMULATOR_UDID"] != null) {
        found += CaptureIntegritySignals.EMULATOR
    }
    val files = NSFileManager.defaultManager
    if (JAILBREAK_PATHS.any { files.fileExistsAtPath(it) }) found += CaptureIntegritySignals.ROOT
    for (i in 0u until _dyld_image_count()) {
        val name = _dyld_get_image_name(i)?.toKString()?.lowercase() ?: continue
        if (HOOK_LIBRARIES.any { name.contains(it) }) {
            found += CaptureIntegritySignals.HOOK
            break
        }
    }
    return found
}

package net.iriscan.sdk.face.impl

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.invoke
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import net.iriscan.sdk.face.CaptureIntegritySignals
import platform.Foundation.NSFileManager
import platform.Foundation.NSProcessInfo
import platform.posix.RTLD_NOW
import platform.posix.dlopen
import platform.posix.dlsym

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
    if (loadedImageNames().any { name -> HOOK_LIBRARIES.any { name.contains(it) } }) {
        found += CaptureIntegritySignals.HOOK
    }
    return found
}

/**
 * The libraries loaded into the process, lower case. Kotlin/Native does not declare dyld's image functions
 * (mach-o/dyld.h), so they are looked up by name.
 */
@OptIn(ExperimentalForeignApi::class)
private fun loadedImageNames(): List<String> {
    val process = dlopen(null, RTLD_NOW) ?: return emptyList()
    val count = dlsym(process, "_dyld_image_count")
        ?.reinterpret<CFunction<() -> UInt>>() ?: return emptyList()
    val name = dlsym(process, "_dyld_get_image_name")
        ?.reinterpret<CFunction<(UInt) -> CPointer<ByteVar>?>>() ?: return emptyList()
    val images = count()
    return (0u until images).mapNotNull { name(it)?.toKString()?.lowercase() }
}

package net.iriscan.sdk.iris

import net.iriscan.sdk.iris.impl.IrisTemplate

/**
 * Iris templates read once and kept in memory for repeated 1:N searches with
 * [IrisMatcher.identify]. Create it with [IrisMatcher.gallery].
 *
 * Searching a list of templates reads every template of the list on every search, which takes
 * longer than comparing them. A gallery reads them once, so each search only compares.
 *
 * A gallery cannot be changed after it is made: to add or remove a template, make a new one.
 * Because nothing in it changes, several threads can search the same gallery at the same time.
 */
class IrisGallery internal constructor(
    /** Templates made by SDK 0.7 or later, null where the template is an older one. */
    internal val templates: Array<IrisTemplate?>,
    /** Templates made by SDK versions before 0.7, null where the template is a newer one. */
    internal val legacy: Array<ByteArray?>,
) {
    /** Number of templates, in the order of the list the gallery was made from. */
    val size: Int get() = templates.size
}

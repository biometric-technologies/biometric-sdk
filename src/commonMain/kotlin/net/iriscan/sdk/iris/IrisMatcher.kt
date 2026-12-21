package net.iriscan.sdk.iris

import net.iriscan.sdk.core.io.DataBytes
import net.iriscan.sdk.core.record.BiometricRecord

/**
 * @author Slava Gornostal
 *
 * Compares iris templates made by [IrisEncoder].
 *
 * A damaged IR2 template (one that starts with the bytes "IR2" but whose length does not match
 * its header, or whose header has another version, another number of bits per cell, or 0 rows
 * or 0 columns) makes the functions below throw IllegalArgumentException when they read it:
 * [matches] and [score] read both templates when both are IR2 templates; [identify] and
 * [matchesAny] read the probe when the list is not empty, and every template of the list when
 * the probe is an IR2 template, so one damaged template in the list stops the search. On iOS
 * the exception ends the app, because these functions are not marked @Throws.
 */
interface IrisMatcher {
    /**
     * Matches one biometric record template with other
     * @return true if they matches
     * */
    fun matches(sample1: BiometricRecord, sample2: BiometricRecord): Boolean
    fun matchesAny(sample1: BiometricRecord, samples: List<BiometricRecord>): Boolean

    /**
     * Matches one template with other
     * @return true if they matches
     * */
    fun matches(sample1: DataBytes, sample2: DataBytes): Boolean
    fun matchesAny(sample1: DataBytes, samples: List<DataBytes>): Boolean

    /**
     * Similarity of two templates, 0.0-1.0 (1 - normalized Hamming distance).
     * Compare with [IrisMatchProperties.threshold].
     * */
    fun score(sample1: DataBytes, sample2: DataBytes): Double

    /**
     * Finds the most similar template in [samples] (1:N search).
     * @return the best candidate, or null if [samples] is empty or nothing reaches the threshold
     * */
    fun identify(sample: DataBytes, samples: List<DataBytes>): IrisMatch?

    /**
     * Reads [samples] once and keeps them in memory, for repeated 1:N searches with
     * identify(sample, gallery, threads). Unlike [identify] over a list, every template is read
     * here, so a damaged IR2 template in [samples] makes this function throw
     * IllegalArgumentException whatever the probe will be.
     * */
    fun gallery(samples: List<DataBytes>): IrisGallery

    /**
     * Finds the most similar template in [gallery] (1:N search). The result is the same as
     * [identify] over the list the gallery was made from, including the first index among equal
     * scores. The search is split into [threads] parts of consecutive templates that are compared
     * at the same time; 1 searches on the calling thread only. Several threads may call this
     * function on the same gallery at the same time.
     * @return the best candidate, or null if [gallery] is empty or nothing reaches the threshold
     * @throws IllegalArgumentException if [threads] is less than 1 or the probe is a damaged IR2 template
     * */
    fun identify(sample: DataBytes, gallery: IrisGallery, threads: Int): IrisMatch?
}

/**
 * Result of a 1:N search.
 * @property index position of the template in the searched list
 * @property score similarity, 0.0-1.0
 */
data class IrisMatch(val index: Int, val score: Double)

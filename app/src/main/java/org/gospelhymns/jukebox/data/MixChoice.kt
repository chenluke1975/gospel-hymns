package org.gospelhymns.jukebox.data

import org.gospelhymns.jukebox.AudioMix

internal data class MixResolution(val mix: AudioMix, val note: String?)

internal fun resolvePreferredMix(
    preferred: AudioMix,
    hasVocal: Boolean,
    hasInstrumental: Boolean,
): MixResolution {
    val vocalLabel = "演唱"
    val pianoLabel = "鋼琴"
    val wantVocal = preferred == AudioMix.Vocal
    val hasWanted = if (wantVocal) hasVocal else hasInstrumental
    if (hasWanted) return MixResolution(preferred, null)
    val hasOther = if (wantVocal) hasInstrumental else hasVocal
    if (!hasOther) return MixResolution(preferred, null)
    val fallback = if (wantVocal) AudioMix.Instrumental else AudioMix.Vocal
    val missing = if (wantVocal) vocalLabel else pianoLabel
    val used = if (fallback == AudioMix.Vocal) vocalLabel else pianoLabel
    return MixResolution(fallback, "這首沒有$missing，改播$used。")
}

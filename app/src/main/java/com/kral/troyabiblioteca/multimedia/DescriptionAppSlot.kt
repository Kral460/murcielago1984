package com.kral.troyabiblioteca.multimedia

import java.text.Normalizer

enum class MediaSupportType {
    PHOTOS,
    VIDEOS,
    BOTH;

    fun label(): String = when (this) {
        PHOTOS -> "fotos"
        VIDEOS -> "videos"
        BOTH -> "fotos y videos"
    }

    fun supportsPhoto(): Boolean = this == PHOTOS || this == BOTH
    fun supportsVideo(): Boolean = this == VIDEOS || this == BOTH
}

data class DescriptionAppSlot(
    val slotIndex: Int,
    val packageName: String,
    val rawSupportText: String,
    val supportType: MediaSupportType
) {
    fun supports(isVideo: Boolean): Boolean =
        if (isVideo) supportType.supportsVideo() else supportType.supportsPhoto()
}

object SupportTextParser {
    private val diacriticsRegex = Regex("\\p{InCombiningDiacriticalMarks}+")

    fun normalizeText(input: String): String {
        val trimmed = input.trim().lowercase()
        if (trimmed.isEmpty()) return ""
        val decomposed = Normalizer.normalize(trimmed, Normalizer.Form.NFD)
        return diacriticsRegex.replace(decomposed, "").replace(Regex("\\s+"), " ")
    }

    fun parseSupport(rawInput: String): MediaSupportType {
        val n = normalizeText(rawInput)
        if (n.isEmpty()) return MediaSupportType.PHOTOS

        val hasBothWord = n.contains("ambos") || n.contains("todo") || n.contains("todos")
        val mentionsVideo = n.contains("video")
        val mentionsPhoto = n.contains("foto") || n.contains("imagen") || n.contains("captura")

        val noVideo = n.contains("sin video") || n.contains("no video") || n.contains("solo foto") || n.contains("solo imagen")
        val noPhoto = n.contains("sin foto") || n.contains("no foto") || n.contains("sin imagen") || n.contains("solo video")

        if (hasBothWord && !noVideo && !noPhoto) return MediaSupportType.BOTH
        if (mentionsVideo && mentionsPhoto && !noVideo && !noPhoto) return MediaSupportType.BOTH
        if (mentionsVideo && !noVideo) return MediaSupportType.VIDEOS
        if (mentionsPhoto && !noPhoto) return MediaSupportType.PHOTOS

        return MediaSupportType.PHOTOS
    }

    fun isExplicitlyEmptyOrAmbiguous(rawInput: String): Boolean {
        val n = normalizeText(rawInput)
        if (n.isEmpty()) return true
        val hasKnownToken = n.contains("foto") || n.contains("imagen") || n.contains("captura") ||
            n.contains("video") || n.contains("ambos") || n.contains("todo")
        return !hasKnownToken
    }
}

object RandomDescriptionPicker {
    fun pick(slots: List<DescriptionAppSlot>, isVideo: Boolean): DescriptionAppSlot? {
        val valid = slots.filter { it.packageName.isNotBlank() && it.supports(isVideo) }
        if (valid.isEmpty()) return null
        return valid.random()
    }
}

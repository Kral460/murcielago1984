package com.kral.troyabiblioteca.multimedia

import android.content.Context

class DescriptionAppRepository(context: Context) {

    companion object {
        const val MAX_SLOTS = 10
        private const val PREFS_NAME = "troya_multimedia_apps_prefs"
        private const val KEY_PKG_PREFIX = "slot_pkg_"
        private const val KEY_RAW_PREFIX = "slot_raw_"
        private const val KEY_TYPE_PREFIX = "slot_type_"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAllSlots(): List<DescriptionAppSlot> {
        val result = mutableListOf<DescriptionAppSlot>()
        for (i in 1..MAX_SLOTS) {
            val pkg = prefs.getString("$KEY_PKG_PREFIX$i", "").orEmpty().trim()
            val raw = prefs.getString("$KEY_RAW_PREFIX$i", "").orEmpty().trim()
            val typeName = prefs.getString("$KEY_TYPE_PREFIX$i", MediaSupportType.PHOTOS.name)
            val supportType = runCatching {
                MediaSupportType.valueOf(typeName ?: MediaSupportType.PHOTOS.name)
            }.getOrDefault(MediaSupportType.PHOTOS)
            result.add(DescriptionAppSlot(i, pkg, raw, supportType))
        }
        return result
    }

    fun getConfiguredSlots(): List<DescriptionAppSlot> =
        loadAllSlots().filter { it.packageName.isNotBlank() }

    fun saveSlot(packageName: String, rawSupportText: String): SaveResult {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) {
            return SaveResult(false, -1, MediaSupportType.PHOTOS, false)
        }

        val supportType = SupportTextParser.parseSupport(rawSupportText)
        val rawClean = rawSupportText.trim().ifEmpty { supportType.label() }
        val slots = loadAllSlots().toMutableList()

        val existingIndex = slots.indexOfFirst { it.packageName.equals(pkg, ignoreCase = true) }
        val targetSlot = if (existingIndex >= 0) {
            existingIndex + 1
        } else {
            val freeSlot = slots.firstOrNull { it.packageName.isBlank() }
            if (freeSlot == null) {
                return SaveResult(false, -1, supportType, false)
            }
            freeSlot.slotIndex
        }

        prefs.edit()
            .putString("$KEY_PKG_PREFIX$targetSlot", pkg)
            .putString("$KEY_RAW_PREFIX$targetSlot", rawClean)
            .putString("$KEY_TYPE_PREFIX$targetSlot", supportType.name)
            .apply()

        return SaveResult(true, targetSlot, supportType, existingIndex >= 0)
    }

    fun clearSlot(slotIndex: Int): Boolean {
        if (slotIndex !in 1..MAX_SLOTS) return false
        prefs.edit()
            .remove("$KEY_PKG_PREFIX$slotIndex")
            .remove("$KEY_RAW_PREFIX$slotIndex")
            .remove("$KEY_TYPE_PREFIX$slotIndex")
            .apply()
        return true
    }

    fun buildPreviewText(packageName: String, rawSupportText: String): String {
        val pkg = packageName.trim()
        val configuredCount = getConfiguredSlots().size
        val pkgLabel = if (pkg.isEmpty()) "ninguno" else pkg

        if (pkg.isEmpty() && rawSupportText.trim().isEmpty()) {
            return "Paquete: ninguno · Soporte: sin definir · Espacios: $configuredCount/$MAX_SLOTS"
        }

        val parsed = SupportTextParser.parseSupport(rawSupportText)
        val ambiguous = SupportTextParser.isExplicitlyEmptyOrAmbiguous(rawSupportText)
        val supportLabel = if (ambiguous) {
            "por defecto ${parsed.label()}"
        } else {
            parsed.label()
        }

        return "Paquete: $pkgLabel · Soporte: $supportLabel · Espacios: $configuredCount/$MAX_SLOTS"
    }

    data class SaveResult(
        val success: Boolean,
        val slotIndex: Int,
        val supportType: MediaSupportType,
        val updatedExisting: Boolean
    )
}

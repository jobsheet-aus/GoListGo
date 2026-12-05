package net.golistgo.app

internal const val DISPLAY_NAME_MAX_LENGTH = 50

internal fun requiresDisplayName(name: String?): Boolean {
    val trimmed = name.orEmpty().trim()

    return trimmed.isEmpty() ||
        trimmed.length > DISPLAY_NAME_MAX_LENGTH ||
        trimmed.endsWith("@")
}

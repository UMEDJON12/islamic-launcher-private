package com.tjlauncher.app.diagnostics

import java.util.Locale

/** Reduced diagnostic export: only known UI enum values can be emitted as strings. */
internal object DiagnosticSettingsPrivacy {
    private const val REDACTED = "[redacted]"
    private val appScopedPrefixes = listOf("icon_", "lock_", "hide_", "label_")
    private val uiChoices = mapOf(
        "theme" to setOf("system", "light", "dark"),
        "iconShape" to setOf("default", "circle", "square", "rounded", "smooth", "drop"),
        "badgePosition" to setOf("topLeft", "topRight", "bottomLeft", "bottomRight"),
        "widgetResizeMode" to setOf("auto", "frame", "dialog"),
        "effect" to setOf("none", "fade", "slide", "scale"),
        "immersion" to setOf("", "status", "navigation", "both"),
        "drawerOverscroll" to setOf("system", "glow", "off"),
        "drawerLegacyBackdrop" to setOf("none", "dim", "blur")
    )
    private val privateFields = setOf(
        "lat", "lon", "lng", "latitude", "longitude", "coordinates", "gpscoordinates",
        "city", "cityname", "place", "placeid", "location", "locationid",
        "label", "applabel", "appname", "username",
        "key", "apikey", "accesskey", "privatekey", "secret", "password", "pin", "passcode",
        "token", "authtoken", "accesstoken", "refreshtoken",
        "notification", "notifications", "notificationtext", "notificationtitle",
        "notificationbody", "notificationmessage", "notificationcontent"
    )

    /** Null means omit the entire app-scoped entry, including its potentially identifying key. */
    fun publicValue(key: String, value: Any?): Any? {
        val lower = key.lowercase(Locale.ROOT)
        if (appScopedPrefixes.any { lower.startsWith(it) }) return null
        val normalized = lower.filter(Char::isLetterOrDigit)
        if (normalized in privateFields) return REDACTED
        val choices = uiChoices[key]
        if (choices != null) return if (value is String && value in choices) value else REDACTED
        return if (value is Boolean || value is Number) value else REDACTED
    }
}

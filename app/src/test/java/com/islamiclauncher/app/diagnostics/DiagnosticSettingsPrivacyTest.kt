package com.islamiclauncher.app.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiagnosticSettingsPrivacyTest {
    @Test fun safeUiChoicesRemainReadable() {
        val values = mapOf(
            "theme" to "dark", "iconShape" to "circle", "badgePosition" to "bottomRight",
            "widgetResizeMode" to "frame", "effect" to "scale", "immersion" to "",
            "drawerOverscroll" to "glow", "drawerLegacyBackdrop" to "blur"
        )
        values.forEach { (key, value) -> assertEquals(value, DiagnosticSettingsPrivacy.publicValue(key, value)) }
    }

    @Test fun unrecognizedOrWronglyTypedUiValuesCannotLeak() {
        assertEquals("[redacted]", DiagnosticSettingsPrivacy.publicValue("theme", "A restored personal string"))
        assertEquals("[redacted]", DiagnosticSettingsPrivacy.publicValue("effect", 42))
        assertEquals("[redacted]", DiagnosticSettingsPrivacy.publicValue("unknown", "custom data"))
    }

    @Test fun sensitiveScalarsAreMaskedRegardlessOfType() {
        val values = mapOf(
            "LATITUDE" to 37.5, "lon" to 68.1, "lng" to "68.1",
            "place" to mapOf("lat" to 37.5, "label" to "City"), "placeId" to 123,
            "city" to "City", "api_key" to 123456, "notificationText" to "Private text",
            "Notification-Title" to 1234, "appLabel" to "Private label"
        )
        values.forEach { (key, value) -> assertEquals("[redacted]", DiagnosticSettingsPrivacy.publicValue(key, value)) }
    }

    @Test fun appScopedKeysAreDroppedAndOtherScalarSettingsArePreserved() {
        listOf("label_", "icon_", "lock_", "hide_", "LABEL_").forEach {
            assertNull(DiagnosticSettingsPrivacy.publicValue(it + "com.example.app", "label"))
        }
        assertEquals(true, DiagnosticSettingsPrivacy.publicValue("diagnosticsEnabled", true))
        assertEquals(4, DiagnosticSettingsPrivacy.publicValue("homeColumns", 4))
    }
}

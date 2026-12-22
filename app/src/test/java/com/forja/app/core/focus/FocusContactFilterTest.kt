package com.forja.app.core.focus

import android.app.Notification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusContactFilterTest {

    private val allowed = listOf(
        AllowedContact("Mama", "+40722111222"),
        AllowedContact("Ștefan Popescu", "0744 555 666"),
        AllowedContact("Alex")
    )

    @Test
    fun classifyDetectsCallsMessagesAndWhatsApp() {
        assertEquals(IncomingKind.WHATSAPP_MESSAGE, FocusContactFilter.classify("com.whatsapp", Notification.CATEGORY_MESSAGE))
        assertEquals(IncomingKind.WHATSAPP_CALL, FocusContactFilter.classify("com.whatsapp", Notification.CATEGORY_CALL))
        assertEquals(IncomingKind.WHATSAPP_CALL, FocusContactFilter.classify("com.whatsapp.w4b", null, isCallStyle = true))
        assertEquals(IncomingKind.CALL, FocusContactFilter.classify("com.samsung.android.incallui", Notification.CATEGORY_CALL))
        assertEquals(IncomingKind.MESSAGE, FocusContactFilter.classify("com.google.android.apps.messaging", Notification.CATEGORY_MESSAGE))
        assertEquals(IncomingKind.OTHER, FocusContactFilter.classify("com.zhiliaoapp.musically", null))
    }

    @Test
    fun matchAllowedMatchesByNormalizedPhoneDigitsAndDiacriticInsensitiveName() {
        // Romanian local format 0722... vs E.164 +40722...
        val byPhone = FocusContactFilter.matchAllowed(
            title = "0722 111 222",
            text = "Salut",
            personNames = emptyList(),
            personUris = emptyList(),
            allowed = allowed
        )
        assertEquals("Mama", byPhone?.name)

        // Person URI tel:+40744555666
        val byUri = FocusContactFilter.matchAllowed(
            title = "Necunoscut",
            text = "Te sun",
            personNames = emptyList(),
            personUris = listOf("tel:+40744555666"),
            allowed = allowed
        )
        assertEquals("Ștefan Popescu", byUri?.name)

        // WhatsApp title with unread message count & diacritics stripped
        val byWaName = FocusContactFilter.matchAllowed(
            title = "Stefan Popescu (3 mesaje)",
            text = "Hai la alergare",
            personNames = listOf("Stefan Popescu"),
            personUris = emptyList(),
            allowed = allowed
        )
        assertEquals("Ștefan Popescu", byWaName?.name)

        // WhatsApp unknown push-name prefix ~
        val byTilde = FocusContactFilter.matchAllowed(
            title = "~Alex",
            text = "Unde ești?",
            personNames = emptyList(),
            personUris = emptyList(),
            allowed = allowed
        )
        assertEquals("Alex", byTilde?.name)

        // Stranger must NOT match
        val stranger = FocusContactFilter.matchAllowed(
            title = "Curier Fan",
            text = "Coletul ajunge azi",
            personNames = listOf("Curier Fan"),
            personUris = listOf("tel:+40799000111"),
            allowed = allowed
        )
        assertNull(stranger)
    }

    @Test
    fun shouldIgnoreSkipsGroupChatsSummariesAndSystemNotifications() {
        // Group summary
        assertTrue(
            FocusContactFilter.shouldIgnore(
                IncomingKind.WHATSAPP_MESSAGE, "WhatsApp", "3 messages from 2 chats",
                Notification.FLAG_GROUP_SUMMARY, isGroupConversation = false
            )
        )
        // Noisy WhatsApp group chat
        assertTrue(
            FocusContactFilter.shouldIgnore(
                IncomingKind.WHATSAPP_MESSAGE, "Grup Birou", "Mama: Buna",
                0, isGroupConversation = true
            )
        )
        // WhatsApp system check
        assertTrue(
            FocusContactFilter.shouldIgnore(
                IncomingKind.WHATSAPP_MESSAGE, "WhatsApp", "Checking for new messages",
                Notification.FLAG_ONGOING_EVENT, isGroupConversation = false
            )
        )
        // Missed call should not ring loud after the fact
        assertTrue(
            FocusContactFilter.shouldIgnore(
                IncomingKind.CALL, "Missed call", "Mama",
                0, isGroupConversation = false
            )
        )
        // Real incoming WhatsApp direct message MUST NOT be ignored
        assertFalse(
            FocusContactFilter.shouldIgnore(
                IncomingKind.WHATSAPP_MESSAGE, "Mama", "Mă suni când poți?",
                0, isGroupConversation = false
            )
        )
        // Real incoming ongoing call notification MUST NOT be ignored
        assertFalse(
            FocusContactFilter.shouldIgnore(
                IncomingKind.WHATSAPP_CALL, "Mama", "Incoming voice call",
                Notification.FLAG_ONGOING_EVENT, isGroupConversation = false
            )
        )
    }

    @Test
    fun channelTogglesAndJsonCodecWorkCleanly() {
        assertTrue(FocusContactFilter.isChannelAllowed(IncomingKind.WHATSAPP_MESSAGE, allowCalls = false, allowMessages = true, includeWhatsApp = true))
        assertFalse(FocusContactFilter.isChannelAllowed(IncomingKind.WHATSAPP_MESSAGE, allowCalls = true, allowMessages = true, includeWhatsApp = false))
        assertFalse(FocusContactFilter.isChannelAllowed(IncomingKind.CALL, allowCalls = false, allowMessages = true, includeWhatsApp = true))
        assertTrue(FocusContactFilter.isChannelAllowed(IncomingKind.WHATSAPP_CALL, allowCalls = true, allowMessages = false, includeWhatsApp = true))

        val encoded = FocusContactFilter.encodeAllowed(allowed)
        val decoded = FocusContactFilter.decodeAllowed(encoded)
        assertNotNull(decoded)
        assertEquals(allowed, decoded)
        assertEquals(emptyList<AllowedContact>(), FocusContactFilter.decodeAllowed("broken-json"))
    }

    @Test
    fun multiOwnerDndCodecPreservesConcurrentFocusWorkoutAndRunning() {
        assertEquals(emptySet<String>(), FocusContactShield.parseOwners("", legacyActive = false))
        assertEquals(setOf(FocusContactShield.OWNER_FOCUS), FocusContactShield.parseOwners("", legacyActive = true))

        val both = setOf(FocusContactShield.OWNER_RUNNING, FocusContactShield.OWNER_WORKOUT)
        val raw = FocusContactShield.encodeOwners(both)
        assertEquals("running|workout", raw)
        assertEquals(both, FocusContactShield.parseOwners(raw, legacyActive = true))

        val afterWorkoutEnds = FocusContactShield.parseOwners(raw, legacyActive = true) - FocusContactShield.OWNER_WORKOUT
        assertEquals(setOf(FocusContactShield.OWNER_RUNNING), afterWorkoutEnds)
    }
}

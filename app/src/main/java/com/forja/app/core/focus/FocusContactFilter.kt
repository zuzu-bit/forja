package com.forja.app.core.focus

import android.app.Notification
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.Normalizer

/** Un contact permis să sune tare în timpul Focus/Detox (apeluri, SMS, WhatsApp). Rămâne strict local. */
@Serializable
data class AllowedContact(
    val name: String,
    val number: String = ""
)

enum class IncomingKind {
    CALL,
    MESSAGE,
    WHATSAPP_CALL,
    WHATSAPP_MESSAGE,
    OTHER
}

/**
 * Motor pur (fără dependențe de sistem) care clasifică notificările de apel/mesaj/WhatsApp
 * și verifică dacă expeditorul se află în lista contactelor permise în Focus.
 */
object FocusContactFilter {

    val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")

    val CALL_PACKAGES = setOf(
        "com.samsung.android.incallui",
        "com.samsung.android.dialer",
        "com.google.android.dialer",
        "com.android.incallui",
        "com.android.dialer",
        "com.android.server.telecom",
        "com.android.phone"
    )

    val SMS_PACKAGES = setOf(
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.android.mms",
        "com.sonyericsson.conversations",
        "com.oneplus.mms",
        "com.miui.mms"
    )

    private val WHATSAPP_SYSTEM_TEXTS = listOf(
        "checking for new messages",
        "se cauta mesaje noi",
        "verificarea mesajelor noi",
        "whatsapp web",
        "backup in progress",
        "copie de rezerva",
        "finished backup",
        "restoring",
        "se restaureaza",
        "linked devices",
        "dispozitive asociate"
    )

    private val MISSED_CALL_HINTS = listOf(
        "missed call",
        "missed voice call",
        "missed video call",
        "apel pierdut",
        "apel nepreluat",
        "apel video pierdut",
        "apel vocal pierdut",
        "ongoing call",
        "apel in curs"
    )

    private val WA_COUNT_SUFFIX = Regex("""\s*\(\d+\s+[^)]+\)\s*$""")
    private val DIACRITICS = Regex("""\p{InCombiningDiacriticalMarks}+""")
    private val PHONE_CANDIDATE = Regex("""\+?\d[\d\s\-().]{6,}\d""")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encodeAllowed(list: List<AllowedContact>): String =
        try { json.encodeToString(list) } catch (_: Exception) { "[]" }

    fun decodeAllowed(raw: String?): List<AllowedContact> {
        if (raw.isNullOrBlank()) return emptyList()
        return try { json.decodeFromString<List<AllowedContact>>(raw) } catch (_: Exception) { emptyList() }
    }

    fun classify(pkg: String, category: String?, isCallStyle: Boolean = false): IncomingKind {
        val isCall = isCallStyle || category == Notification.CATEGORY_CALL
        if (pkg in WHATSAPP_PACKAGES) {
            return if (isCall) IncomingKind.WHATSAPP_CALL else IncomingKind.WHATSAPP_MESSAGE
        }
        if (isCall || pkg in CALL_PACKAGES) return IncomingKind.CALL
        if (pkg in SMS_PACKAGES || category == Notification.CATEGORY_MESSAGE) return IncomingKind.MESSAGE
        return IncomingKind.OTHER
    }

    /**
     * Decide dacă o notificare trebuie ignorată (rezumate de grup, notificări de sistem WhatsApp,
     * apeluri pierdute deja încheiate sau conversații de grup zgomotoase).
     */
    fun shouldIgnore(
        kind: IncomingKind,
        title: String?,
        text: String?,
        flags: Int,
        isGroupConversation: Boolean
    ): Boolean {
        if (kind == IncomingKind.OTHER) return true
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return true
        val isCall = kind == IncomingKind.CALL || kind == IncomingKind.WHATSAPP_CALL
        // Notificările ongoing non-apel (ex. „Se caută mesaje noi”, „Apel în curs”) nu declanșează alertă.
        if (!isCall && (flags and Notification.FLAG_ONGOING_EVENT) != 0) return true
        // Grupurile de WhatsApp rămân silențioase ca să nu te deranjeze conversațiile colective.
        if (isGroupConversation && !isCall) return true

        val normTitle = normalizeText(title)
        val normText = normalizeText(text)
        if (normTitle.isBlank() && normText.isBlank()) return true
        if (normTitle == "whatsapp" || normTitle == "whatsapp business") {
            if (WHATSAPP_SYSTEM_TEXTS.any { normText.contains(it) }) return true
            if (normText.matches(Regex("""\d+\s+(new\s+)?messages?.*""")) ||
                normText.matches(Regex("""\d+\s+mesaje?\s+noi.*"""))
            ) return true
        }
        if (WHATSAPP_SYSTEM_TEXTS.any { normTitle.contains(it) || normText.contains(it) }) return true
        if (MISSED_CALL_HINTS.any { normTitle.contains(it) || normText.contains(it) }) return true
        // Pe WhatsApp, un apel voce/video activ (deja preluat) are „Ongoing voice call” / „Apel vocal în curs”
        if (isCall && (normText.contains("in curs") || normText.contains("ongoing"))) return true
        return false
    }

    fun isChannelAllowed(
        kind: IncomingKind,
        allowCalls: Boolean,
        allowMessages: Boolean,
        includeWhatsApp: Boolean
    ): Boolean = when (kind) {
        IncomingKind.CALL -> allowCalls
        IncomingKind.MESSAGE -> allowMessages
        IncomingKind.WHATSAPP_CALL -> allowCalls && includeWhatsApp
        IncomingKind.WHATSAPP_MESSAGE -> allowMessages && includeWhatsApp
        IncomingKind.OTHER -> false
    }

    /** Normalizează un nume de contact: fără diacritice, fără „(3 mesaje)”, fără prefix „~”, litere mici. */
    fun normalizeName(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var s = raw.trim()
        s = WA_COUNT_SUFFIX.replace(s, "")
        s = s.removePrefix("~").trim()
        return normalizeText(s)
    }

    private fun normalizeText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val decomposed = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD)
        return DIACRITICS.replace(decomposed, "")
            .lowercase()
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /** Extrage doar cifrele și păstrează sufixul relevant (ultimele 9 cifre pt. comparație RO/internațional). */
    fun phoneTail(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val digits = raw.filter { it.isDigit() }
        if (digits.length < 7) return ""
        return if (digits.length > 9) digits.takeLast(9) else digits
    }

    /**
     * Potrivește un expeditor din notificare cu lista contactelor permise:
     * 1) potrivire pe număr de telefon (E.164 / ultimele 9 cifre, din URI `tel:`, titlu sau text);
     * 2) potrivire exactă pe numele normalizat (fără diacritice, fără sufix de număr de mesaje).
     */
    fun matchAllowed(
        title: String?,
        text: String?,
        personNames: List<String>,
        personUris: List<String>,
        allowed: List<AllowedContact>
    ): AllowedContact? {
        if (allowed.isEmpty()) return null

        // 1. Extragem toate numerele candidate din URI-uri și câmpurile notificării.
        val candidateTails = LinkedHashSet<String>()
        for (uri in personUris) {
            if (uri.startsWith("tel:", ignoreCase = true)) {
                val tail = phoneTail(uri.substringAfter(':'))
                if (tail.isNotEmpty()) candidateTails.add(tail)
            }
        }
        listOfNotNull(title, text).forEach { src ->
            PHONE_CANDIDATE.findAll(src).forEach { m ->
                val tail = phoneTail(m.value)
                if (tail.isNotEmpty()) candidateTails.add(tail)
            }
        }
        if (candidateTails.isNotEmpty()) {
            for (c in allowed) {
                val allowedTail = phoneTail(c.number)
                if (allowedTail.isNotEmpty() && allowedTail in candidateTails) return c
            }
        }

        // 2. Potrivire pe nume (titlu + MessagingStyle/Person names).
        val candidateNames = LinkedHashSet<String>()
        fun addName(raw: String?) {
            val n = normalizeName(raw)
            if (n.isNotEmpty()) candidateNames.add(n)
            // Unele notificări de apel au „Apel de la Mama” sau „Incoming call · Mama” sau „Mama · Mobil”
            if (raw != null) {
                for (sep in listOf(" · ", " - ", ": ")) {
                    if (raw.contains(sep)) {
                        raw.split(sep).forEach { part ->
                            val p = normalizeName(part)
                            if (p.length >= 2) candidateNames.add(p)
                        }
                    }
                }
            }
        }
        addName(title)
        personNames.forEach { addName(it) }

        if (candidateNames.isNotEmpty()) {
            for (c in allowed) {
                val target = normalizeName(c.name)
                if (target.isNotEmpty() && target in candidateNames) return c
            }
        }
        return null
    }
}

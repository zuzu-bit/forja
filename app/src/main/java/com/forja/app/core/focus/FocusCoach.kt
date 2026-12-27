package com.forja.app.core.focus

import com.forja.app.core.data.db.FocusSessionEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Motor pur (100% testabil pe JVM, fără dependențe Android) pentru:
 * 1. Clasificarea confidențială în RAM a contextului din [com.forja.app.core.detox.ForjaGuardService.readScreen]
 *    (păstrează DOAR un cod fix de categorie, niciodată textul de pe ecran sau ce tastează utilizatorul).
 * 2. Mesajul contextual de pe ecranul de blocare („Ai deschis Instagram în timpul sesiunii de focus. Mai ai 25 de minute.”)
 *    și sfatul personalizat în funcție de frecvența întreruperilor.
 * 3. Raportul de la finalul sesiunii: durata totală, timpul efectiv de focus, numărul de întreruperi,
 *    principalele surse de distragere și recomandările personalizate.
 * 4. Istoricul zilnic și săptămânal (7 zile) pentru urmărirea progresului pe termen lung.
 */
object FocusCoach {

    /** Secunde după care ecranul de blocare trimite automat utilizatorul pe Ecranul principal (Home). */
    const val AUTO_HOME_SECONDS = 3

    /** Costul cognitiv minim estimat (în secunde) al unei întreruperi blocate, pentru calculul focusului efectiv. */
    const val SWITCH_PENALTY_SEC = 20

    /** Singurele coduri de context permise în memorie și în sincronizarea cu site-ul — niciun text liber nu poate trece. */
    val ALL_CONTEXT_CODES: Set<String> = setOf(
        "reels", "chat", "feed", "video", "shop", "news", "games", "app"
    )

    data class InterruptionCopy(
        val headline: String,
        val countdownNote: String,
        val recommendation: String,
        val contextCode: String,
        val contextLabel: String
    )

    data class DistractionSource(
        val pkg: String,
        val label: String,
        val attempts: Int,
        val sharePct: Int,
        val contextCode: String,
        val contextLabel: String
    )

    data class SessionReport(
        val durationMin: Int,
        val durationSec: Int,
        val effectiveMin: Int,
        val effectiveSec: Int,
        val efficiencyPct: Int,
        val interruptions: Int,
        val aggregatePulses: Int,
        val sources: List<DistractionSource>,
        val headlineAdvice: String,
        val recommendations: List<String>
    )

    data class DayBucket(
        val epochDay: Long,
        val dateKey: String,
        val totalMin: Int,
        val effectiveMin: Int,
        val interruptions: Int,
        val completedSessions: Int
    )

    data class ProgressHistory(
        val todayTotalMin: Int,
        val todayEffectiveMin: Int,
        val todayInterruptions: Int,
        val todaySessions: Int,
        val weekTotalMin: Int,
        val weekEffectiveMin: Int,
        val weekInterruptions: Int,
        val weekEfficiencyPct: Int,
        val days: List<DayBucket>,
        val trendNote: String
    )

    fun contextLabel(code: String): String = when (code) {
        "reels" -> "Video scurt (Reels / Shorts)"
        "chat" -> "Mesaje și chat"
        "feed" -> "Feed social"
        "video" -> "Clipuri și streaming"
        "shop" -> "Cumpărături"
        "news" -> "Știri și navigare"
        "games" -> "Jocuri"
        else -> "Deschidere reflexă"
    }

    /**
     * Analizează în RAM pachetul și textul vizibil al ferestrei active, întorcând EXCLUSIV un cod fix din [ALL_CONTEXT_CODES].
     * Textul brut (`rawScreenText`) nu este reținut, concatenat sau salvat nicăieri.
     */
    fun classifyScreenContext(pkg: String, rawScreenText: String?): String {
        val lowPkg = pkg.lowercase()
        val sample = rawScreenText?.take(2500)?.lowercase().orEmpty()

        // 1. Pachete dedicate de video scurt
        if (lowPkg.contains("musically") || lowPkg.contains("tiktok") || lowPkg.contains("trill")) {
            return "reels"
        }

        // 2. Indicii din fereastra activă (Reels / Shorts / Pentru tine)
        if (sample.contains("reels") || sample.contains("shorts") || sample.contains("for you") || sample.contains("pentru tine")) {
            return "reels"
        }

        // 3. Mesagerie / conversații (inclusiv DM-uri în aplicații sociale)
        val isChatPkg = lowPkg.contains("whatsapp") || lowPkg.contains("telegram") || lowPkg.contains("orca") ||
            lowPkg.contains("messenger") || lowPkg.contains("discord") || lowPkg.contains("viber") || lowPkg.contains("signal")
        val hasChatCue = sample.contains("scrie un mesaj") || sample.contains("type a message") ||
            sample.contains("mesaj...") || sample.contains("message...") || sample.contains("răspunde") ||
            sample.contains("activ acum") || sample.contains("active now") || sample.contains("trimite mesaj")
        if (isChatPkg || hasChatCue) return "chat"

        // 4. Streaming & video lung
        if (lowPkg.contains("youtube") || lowPkg.contains("netflix") || lowPkg.contains("twitch") || lowPkg.contains("disney")) {
            return if (sample.contains("shorts")) "reels" else "video"
        }

        // 5. Cumpărături
        val isShopPkg = lowPkg.contains("emag") || lowPkg.contains("temu") || lowPkg.contains("shein") ||
            lowPkg.contains("amazon") || lowPkg.contains("olx") || lowPkg.contains("vinted") || lowPkg.contains("glovo") || lowPkg.contains("tazz")
        val hasShopCue = sample.contains("adaugă în coș") || sample.contains("add to cart") || sample.contains("comandă acum")
        if (isShopPkg || hasShopCue) return "shop"

        // 6. Jocuri uzuale
        if (lowPkg.contains("game") || lowPkg.contains("supercell") || lowPkg.contains("roblox") || lowPkg.contains("minecraft")) {
            return "games"
        }

        // 7. Rețele sociale & feed
        val isSocialPkg = lowPkg.contains("instagram") || lowPkg.contains("facebook") || lowPkg.contains("twitter") ||
            lowPkg.contains("reddit") || lowPkg.contains("threads") || lowPkg.contains("snapchat") || lowPkg.contains("linkedin") || lowPkg.contains("pinterest")
        val hasFeedCue = sample.contains("comentarii") || sample.contains("aprecieri") || sample.contains("postare") || sample.contains("urmărești")
        if (isSocialPkg || hasFeedCue) return "feed"

        // 8. Browser & știri
        if (lowPkg.contains("chrome") || lowPkg.contains("browser") || lowPkg.contains("sbrowser") || lowPkg.contains("firefox") || lowPkg.contains("googlequicksearchbox")) {
            return "news"
        }

        return "app"
    }

    /** Formatează natural minutele rămase în română („1 minut”, „15 minute”, „25 de minute”). */
    fun formatRemainingMinutes(remainingMin: Int): String = when {
        remainingMin <= 0 -> "mai puțin de un minut"
        remainingMin == 1 -> "1 minut"
        remainingMin % 100 >= 20 || (remainingMin >= 100 && remainingMin % 100 == 0) -> "$remainingMin de minute"
        else -> "$remainingMin minute"
    }

    /**
     * Construiește mesajul contextual afișat imediat pe `FocusBlockActivity` și sfatul adaptat la frecvența întreruperilor.
     * Exemplu exact: „Ai deschis Instagram în timpul sesiunii de focus. Mai ai 25 de minute.”
     */
    fun buildInterruptionCopy(
        appLabel: String,
        kind: String,
        remainingMin: Int,
        attemptNum: Int,
        totalInterruptions: Int,
        contextCode: String
    ): InterruptionCopy {
        val cleanApp = appLabel.removePrefix("Detox:").trim().ifBlank { "aplicația" }
        val sessionWord = if (kind == "detox") "detox" else "focus"
        val remText = formatRemainingMinutes(remainingMin)
        val safeCode = if (contextCode in ALL_CONTEXT_CODES) contextCode else "app"
        val ctxLabel = contextLabel(safeCode)

        val headline = "Ai deschis $cleanApp în timpul sesiunii de $sessionWord. Mai ai $remText."

        val recommendation = when {
            attemptNum <= 1 && totalInterruptions <= 1 -> when (safeCode) {
                "reels" -> "Primul impuls spre video scurt în $cleanApp. Oprește bucla înainte de primul swipe — în 3 secunde revii pe Home."
                "chat" -> "Ai intrat reflex în mesaje ($cleanApp). Activează Scutul Contacte VIP dacă aștepți doar o persoană importantă."
                "shop" -> "Cumpărăturile pot aștepta $remText. Notează ideea pe hârtie și revino la obiectiv."
                else -> "Primul impuls spre $cleanApp e doar un reflex automat. Inspiră adânc cât te întoarcem pe ecranul principal."
            }
            attemptNum == 2 ->
                "A doua încercare pe $cleanApp. Creierul caută o pauză rapidă — bea puțină apă sau pornește Brown Noise în FORJA."
            attemptNum >= 3 && (safeCode == "reels" || safeCode == "feed" || safeCode == "video") ->
                "A $attemptNum-a încercare pe $cleanApp ($ctxLabel). Rupe bucla fizic: pune telefonul în altă cameră sau pornește jocul „Ascunde Telefonul” pe laptop."
            attemptNum >= 3 ->
                "Ai încercat de $attemptNum ori să deschizi $cleanApp. Mută telefonul la cel puțin 2 metri de birou până se încheie sesiunea."
            totalInterruptions >= 4 ->
                "Sunt deja $totalInterruptions întreruperi în această sesiune — schimbă postura: fă 3 respirații lente și lasă telefonul cu ecranul în jos."
            else ->
                "Scutul e activ pentru încă $remText. Fiecare impuls oprit îți păstrează copacul viu."
        }

        return InterruptionCopy(
            headline = headline,
            countdownNote = "Ecranul principal în ${AUTO_HOME_SECONDS}s",
            recommendation = recommendation,
            contextCode = safeCode,
            contextLabel = ctxLabel
        )
    }

    /** Calculează timpul efectiv de focus (în secunde), scăzând timpul petrecut în distrageri și costul de comutare. */
    fun computeEffectiveFocusSec(durationSec: Int, distractedSec: Int, interruptions: Int): Int {
        val safeDur = durationSec.coerceAtLeast(0)
        if (safeDur == 0) return 0
        val penalty = maxOf(distractedSec.coerceAtLeast(0), interruptions.coerceAtLeast(0) * SWITCH_PENALTY_SEC)
        return (safeDur - penalty).coerceIn(0, safeDur)
    }

    /** Generează raportul complet de la finalul sesiunii (metrici, surse principale și sfaturi AI/Coach). */
    fun buildSessionReport(
        session: FocusSessionEntity,
        resolvedLabels: Map<String, String> = emptyMap(),
        extraAppCounts: Map<String, Int> = emptyMap(),
        distractedSec: Int = 0,
        aggregatePulses: Int = 0,
        contextsByPkg: Map<String, String> = emptyMap(),
        nowMs: Long = System.currentTimeMillis()
    ): SessionReport {
        val endAt = session.endAt ?: nowMs
        val durationSec = (((endAt - session.startAt).coerceAtLeast(0L)) / 1000L).toInt()
        val durationMin = (durationSec / 60).coerceAtLeast(if (durationSec >= 30) 1 else 0)

        val blockHits = MindDocs.parseHits(session.blockHits)
        val allPkgs = (blockHits.keys + extraAppCounts.keys).toSet()
        val mergedCounts = allPkgs.associateWith { pkg ->
            maxOf(blockHits[pkg] ?: 0, extraAppCounts[pkg] ?: 0)
        }.filterValues { it > 0 }

        val interruptions = mergedCounts.values.sum()
        val effectiveSec = computeEffectiveFocusSec(durationSec, distractedSec, interruptions)
        val effectiveMin = if (interruptions == 0 && distractedSec < 30) {
            durationMin
        } else {
            (effectiveSec / 60).coerceIn(0, durationMin)
        }
        val efficiencyPct = if (durationSec <= 0) {
            100
        } else {
            ((effectiveSec * 100f) / durationSec).roundToInt().coerceIn(0, 100)
        }

        val sources = mergedCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { (pkg, count) ->
                val rawCode = contextsByPkg[pkg]
                val code = if (rawCode != null && rawCode in ALL_CONTEXT_CODES) rawCode else classifyScreenContext(pkg, null)
                val share = if (interruptions > 0) ((count * 100f) / interruptions).roundToInt().coerceIn(1, 100) else 0
                DistractionSource(
                    pkg = pkg,
                    label = resolvedLabels[pkg]?.takeIf { it.isNotBlank() } ?: pkg,
                    attempts = count,
                    sharePct = share,
                    contextCode = code,
                    contextLabel = contextLabel(code)
                )
            }

        val top = sources.firstOrNull()
        val earlyStop = session.endedBy == "user" && session.withered
        val recommendations = ArrayList<String>(3)

        val headlineAdvice = when {
            interruptions == 0 && !earlyStop ->
                "Concentrare curată ($efficiencyPct% timp efectiv). Nicio aplicație nu ți-a spart ritmul."
            interruptions == 0 && earlyStop ->
                "Nicio aplicație blocată deschisă, dar ai oprit sesiunea mai devreme."
            interruptions in 1..2 ->
                "Doar ${if (interruptions == 1) "o întrerupere" else "2 întreruperi"} — Auto-Home în 3s ți-a păstrat $efficiencyPct% din focus."
            top != null && top.attempts >= 3 ->
                "${top.label} a generat ${top.sharePct}% din întreruperi (${top.contextLabel})."
            else ->
                "$interruptions întreruperi din ${sources.size} aplicații — atenția s-a fragmentat spre final."
        }

        when {
            interruptions == 0 && !earlyStop -> {
                val nextTarget = (durationMin + 10).coerceIn(25, 90)
                recommendations += "Ritmul tău e stabil: la următoarea sesiune poți urca durata la $nextTarget de minute sau poți păstra același interval cu o pauză scurtă de mișcare."
                recommendations += "Deschide Concentrare pe laptop dacă vrei să transformi sesiunea într-o pagină din Cartea Mea."
            }
            earlyStop -> {
                val easier = (session.plannedMin.takeIf { it > 15 }?.minus(10) ?: 20).coerceAtLeast(15)
                recommendations += "Alege data viitoare o fereastră mai scurtă ($easier minute) pe care să o duci sigur până la capăt — consecvența bate sesiunile prea lungi."
            }
            top != null && (top.contextCode == "reels" || top.contextCode == "feed" || top.contextCode == "video") -> {
                recommendations += "Pentru ${top.label} (${top.contextLabel}), cel mai eficient antidot este distanța fizică: folosește jocul „Ascunde Telefonul” din secțiunea Găsire pe laptop."
                if (interruptions >= 3) {
                    recommendations += "Pornește sunetul Brown Noise sau Binaural 40 Hz în FORJA în primele 10 minute, când apar cele mai multe deschideri reflexe."
                }
            }
            top != null && top.contextCode == "chat" -> {
                recommendations += "Mesajele din ${top.label} te-au scos din ritm: activează Scutul Contacte VIP ca doar 1–2 persoane esențiale să sune, iar restul să aștepte finalul sesiunii."
            }
            else -> {
                if (top != null) {
                    recommendations += "Consemnează ${top.label} înainte să începi lucrul greu și ține telefonul cu ecranul în jos în primele 15 minute."
                }
            }
        }

        if (aggregatePulses >= 5 && recommendations.size < 3) {
            recommendations += "Am detectat $aggregatePulses interacțiuni rapide în afara sesiunii (numărate agregat, fără text salvat) — o pauză de 2 minute departe de ecran resetează impulsul de scroll."
        }

        return SessionReport(
            durationMin = durationMin,
            durationSec = durationSec,
            effectiveMin = effectiveMin,
            effectiveSec = effectiveSec,
            efficiencyPct = efficiencyPct,
            interruptions = interruptions,
            aggregatePulses = aggregatePulses.coerceAtLeast(0),
            sources = sources,
            headlineAdvice = headlineAdvice,
            recommendations = recommendations.take(3)
        )
    }

    /** Construiește istoricul pe azi și ultimele 7 zile din sesiunile salvate în Room. */
    fun buildProgressHistory(
        sessions: List<FocusSessionEntity>,
        distractedSecBySession: Map<Long, Int> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): ProgressHistory {
        val todayDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val todayEpoch = todayDate.toEpochDay()
        val startEpoch = todayEpoch - 6

        val bucketsMap = LinkedHashMap<Long, MutableList<FocusSessionEntity>>()
        for (ep in startEpoch..todayEpoch) {
            bucketsMap[ep] = ArrayList()
        }

        for (s in sessions) {
            val end = s.endAt ?: continue
            if (end < s.startAt) continue
            val ep = Instant.ofEpochMilli(s.startAt).atZone(zone).toLocalDate().toEpochDay()
            bucketsMap[ep]?.add(s)
        }

        val days = (startEpoch..todayEpoch).map { ep ->
            val dayList = bucketsMap[ep].orEmpty()
            var totalSec = 0
            var effSec = 0
            var hitsCount = 0
            var completed = 0
            for (s in dayList) {
                val end = s.endAt ?: continue
                val dSec = (((end - s.startAt).coerceAtLeast(0L)) / 1000L).toInt()
                val sHits = MindDocs.parseHits(s.blockHits).values.sum()
                val sDist = distractedSecBySession[s.id] ?: 0
                totalSec += dSec
                effSec += computeEffectiveFocusSec(dSec, sDist, sHits)
                hitsCount += sHits
                if (!s.withered && dSec >= 60) completed++
            }
            DayBucket(
                epochDay = ep,
                dateKey = LocalDate.ofEpochDay(ep).toString(),
                totalMin = totalSec / 60,
                effectiveMin = effSec / 60,
                interruptions = hitsCount,
                completedSessions = completed
            )
        }

        val today = days.last()
        val weekTotalMin = days.sumOf { it.totalMin }
        val weekEffectiveMin = days.sumOf { it.effectiveMin }
        val weekInterruptions = days.sumOf { it.interruptions }
        val weekEfficiencyPct = if (weekTotalMin <= 0) {
            100
        } else {
            ((weekEffectiveMin * 100f) / weekTotalMin).roundToInt().coerceIn(0, 100)
        }

        val firstHalfEff = days.take(3).sumOf { it.effectiveMin }
        val secondHalfEff = days.takeLast(3).sumOf { it.effectiveMin }
        val trendNote = when {
            weekTotalMin == 0 -> "Pornește o sesiune de Focus pentru a construi graficul săptămânal."
            secondHalfEff > firstHalfEff + 15 -> "În creștere: ultimele 3 zile aduc mai mult focus efectiv decât începutul săptămânii."
            weekInterruptions == 0 && weekEffectiveMin >= 25 -> "Săptămână impecabilă: 0 întreruperi în sesiunile finalizate."
            weekEfficiencyPct >= 85 -> "Ritm solid: $weekEfficiencyPct% din timpul de sesiune a fost focus efectiv."
            else -> "Ai oprit $weekInterruptions încercări de distragere în ultimele 7 zile — Scutul lucrează pentru tine."
        }

        return ProgressHistory(
            todayTotalMin = today.totalMin,
            todayEffectiveMin = today.effectiveMin,
            todayInterruptions = today.interruptions,
            todaySessions = today.completedSessions,
            weekTotalMin = weekTotalMin,
            weekEffectiveMin = weekEffectiveMin,
            weekInterruptions = weekInterruptions,
            weekEfficiencyPct = weekEfficiencyPct,
            days = days,
            trendNote = trendNote
        )
    }
}

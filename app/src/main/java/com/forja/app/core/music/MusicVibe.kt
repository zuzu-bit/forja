package com.forja.app.core.music

/**
 * Vibe-uri instant de antrenament / alergare și suport pentru link de playlist propriu (Spotify sau YouTube),
 * astfel încât muzica să funcționeze din prima secundă chiar și cu istoric local zero.
 */
enum class WorkoutVibe(
    val code: String,
    val label: String,
    val shortLabel: String,
    val subtitle: String,
    val searchQuery: String
) {
    NONE("none", "Lista ta", "LISTA TA", "Mix, Noi, Vechi sau Apreciate", ""),
    POWER("power", "Gym Power", "GYM POWER", "Energie mare pentru serii grele", "gym workout power motivation"),
    PHONK("phonk", "Phonk", "PHONK", "Bass intens pentru sală", "workout phonk gym"),
    HIPHOP("hiphop", "Hip-Hop", "HIP-HOP", "Rap și ritm pentru forță", "hip hop workout gym"),
    ROCK("rock", "Rock", "ROCK", "Chitare și adrenalină", "rock workout gym anthems"),
    CARDIO("cardio", "Cardio BPM", "CARDIO BPM", "Ritm susținut 160+ BPM pentru alergare", "running cardio 160 bpm workout"),
    CUSTOM("custom", "Playlist propriu", "PLAYLIST PROPRIU", "Link din Spotify sau YouTube", "");

    companion object {
        fun of(code: String?): WorkoutVibe = entries.firstOrNull { it.code == code } ?: NONE
        val presets: List<WorkoutVibe> = listOf(NONE, POWER, PHONK, HIPHOP, ROCK, CARDIO, CUSTOM)
    }
}

data class ParsedPlaylistLink(
    val pkg: String,
    /** URI nativ pentru MediaController.playFromUri (ex. spotify:playlist:id). */
    val mediaUri: String,
    /** URI cu auto-play pentru ACTION_VIEW (ex. spotify:playlist:id:play sau URL https YouTube). */
    val viewUri: String,
    val displayKind: String
)

object CustomPlaylistParser {
    private val SPOTIFY_URL = Regex(
        """https?://open\.spotify\.com/(?:intl-[a-z]{2}/)?(playlist|album|track|artist)/([A-Za-z0-9]+)""",
        RegexOption.IGNORE_CASE
    )
    private val SPOTIFY_URI = Regex(
        """^spotify:(playlist|album|track|artist):([A-Za-z0-9]+)(?::play)?$""",
        RegexOption.IGNORE_CASE
    )
    private val YOUTUBE_URL = Regex(
        """https?://(?:(?:www|m|music)\.)?(?:youtube\.com/\S+|youtu\.be/\S+)""",
        RegexOption.IGNORE_CASE
    )

    fun parse(raw: String?): ParsedPlaylistLink? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        SPOTIFY_URI.matchEntire(trimmed)?.let { m ->
            val kind = m.groupValues[1].lowercase()
            val id = m.groupValues[2]
            val base = "spotify:$kind:$id"
            val play = if (kind == "playlist" || kind == "album") "$base:play" else base
            return ParsedPlaylistLink(MusicKind.SPOTIFY, base, play, "Spotify")
        }
        SPOTIFY_URL.find(trimmed)?.let { m ->
            val kind = m.groupValues[1].lowercase()
            val id = m.groupValues[2]
            val base = "spotify:$kind:$id"
            val play = if (kind == "playlist" || kind == "album") "$base:play" else base
            return ParsedPlaylistLink(MusicKind.SPOTIFY, base, play, "Spotify")
        }
        YOUTUBE_URL.find(trimmed)?.let { m ->
            val url = m.value
            val pkg = if (url.contains("music.youtube.com", ignoreCase = true)) MusicKind.YT_MUSIC else MusicKind.YOUTUBE
            val label = if (pkg == MusicKind.YT_MUSIC) "YouTube Music" else "YouTube"
            return ParsedPlaylistLink(pkg, url, url, label)
        }
        return null
    }
}

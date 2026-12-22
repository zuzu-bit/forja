package com.forja.app.core.music

import com.forja.app.core.focus.FocusSoundLevel
import com.forja.app.core.focus.FocusSoundPreset
import com.forja.app.core.focus.FocusSoundSynthesizer
import com.forja.app.core.location.RunSoundtrackStore
import com.forja.app.core.location.RunSoundtrackTracker
import com.forja.app.feature.workout.WorkoutMusicSamples
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MusicUpgradesTest {

    @Test
    fun customPlaylistParserHandlesSpotifyAndYouTubeLinksCleanly() {
        val spWeb = CustomPlaylistParser.parse("https://open.spotify.com/intl-ro/playlist/37i9dQZF1DX76Wlfdnj7AP?si=abc123")
        assertNotNull(spWeb)
        assertEquals(MusicKind.SPOTIFY, spWeb!!.pkg)
        assertEquals("spotify:playlist:37i9dQZF1DX76Wlfdnj7AP", spWeb.mediaUri)
        assertEquals("spotify:playlist:37i9dQZF1DX76Wlfdnj7AP:play", spWeb.viewUri)

        val spUri = CustomPlaylistParser.parse("spotify:album:4aawyAB9vmqN3uQ7FjRGTy")
        assertNotNull(spUri)
        assertEquals("spotify:album:4aawyAB9vmqN3uQ7FjRGTy:play", spUri!!.viewUri)

        val yt = CustomPlaylistParser.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertNotNull(yt)
        assertEquals(MusicKind.YOUTUBE, yt!!.pkg)

        val ytm = CustomPlaylistParser.parse("https://music.youtube.com/playlist?list=PL12345")
        assertNotNull(ytm)
        assertEquals(MusicKind.YT_MUSIC, ytm!!.pkg)

        assertNull(CustomPlaylistParser.parse("nu este un link"))
        assertNull(CustomPlaylistParser.parse("   "))
    }

    @Test
    fun workoutVibeLabelsReflectPresetAndCustomLinks() {
        val base = WorkoutMusicSamples.cold
        assertEquals("VIBE · GYM POWER", base.copy(vibe = WorkoutVibe.POWER).label)
        assertEquals("VIBE · PHONK", base.copy(vibe = WorkoutVibe.PHONK).label)
        assertEquals(
            "PLAYLIST PROPRIU",
            base.copy(
                vibe = WorkoutVibe.CUSTOM,
                customPlaylistUrl = "https://open.spotify.com/playlist/37i9dQZF1DX76Wlfdnj7AP"
            ).label
        )
        // Link invalid cu CUSTOM cade curat pe eticheta obișnuită.
        assertEquals("APRECIATE", base.copy(vibe = WorkoutVibe.CUSTOM, customPlaylistUrl = "").label)
    }

    @Test
    fun runSoundtrackTrackerComputesDistancesSkipsShortClipsAndFindsBestPaceSong() {
        val tracker = RunSoundtrackTracker()
        // Piesa 1: 100 s, de la 0 m la 300 m (3.0 m/s = 5:33 /km)
        tracker.onTick("Warmup Song", "Artist A", "Spotify", true, 0.0, 1_000L)
        tracker.onTick("Warmup Song", "Artist A", "Spotify", true, 150.0, 51_000L)
        // Skip scurt de 4 s (ignorată, < 10 s)
        tracker.onTick("Skipped Track", "Artist X", "Spotify", true, 300.0, 101_000L)
        // Piesa 2 (Power Song!): 100 s, de la 305 m la 725 m (420 m în 100 s = 4.2 m/s = 3:58 /km)
        tracker.onTick("Sprint Anthem", "Artist B", "Spotify", true, 305.0, 105_000L)
        tracker.onTick("Sprint Anthem", "Artist B", "Spotify", true, 725.0, 205_000L)

        val splits = tracker.finish(725.0, 205_000L)
        assertEquals(2, splits.size)
        assertEquals("Warmup Song", splits[0].title)
        assertEquals("Sprint Anthem", splits[1].title)
        assertEquals(1, RunSoundtrackTracker.bestSpeedIndex(splits))
        assertTrue(splits[1].paceSecPerKm in 235L..242L)

        val encoded = RunSoundtrackStore.encode(splits)
        val decoded = RunSoundtrackStore.decode(encoded)
        assertEquals(splits, decoded)
    }

    @Test
    fun focusSoundSynthesizerProducesWarmNonZeroStereoSignalForAllPresets() {
        val frames = 2_400 // 100 ms la 24 kHz
        val buf = ShortArray(frames * 2)
        for (preset in FocusSoundPreset.entries) {
            val synth = FocusSoundSynthesizer()
            // Două blocuri ca fade-in-ul să urce.
            synth.renderStereo(buf, frames, preset, FocusSoundLevel.MEDIUM.gain)
            synth.renderStereo(buf, frames, preset, FocusSoundLevel.MEDIUM.gain)
            var energy = 0L
            var diffLR = 0L
            for (i in 0 until frames) {
                val l = buf[i * 2].toInt()
                val r = buf[i * 2 + 1].toInt()
                energy += abs(l) + abs(r)
                diffLR += abs(l - r)
            }
            assertTrue("Presetul $preset trebuie să producă semnal audio nenul", energy > frames * 50L)
            if (preset == FocusSoundPreset.BINAURAL_40HZ) {
                assertTrue("Binaural 40 Hz trebuie să aibă diferență stereo L/R (200 vs 240 Hz)", diffLR > frames * 20L)
            }
        }
    }
}

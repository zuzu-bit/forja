package com.forja.app.feature.activities

import com.forja.app.core.data.db.ActivityMediaEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RunShareAndMovieTest {

    @Test fun normalizeRouteFitsInsideTargetRectAndPreservesOrder() {
        val pts = listOf(
            44.4200 to 26.1000,
            44.4250 to 26.1050,
            44.4300 to 26.1000
        )
        val norm = RunShareRenderer.normalizeRoute(pts, 100f, 200f, 900f, 800f)
        assertEquals(3, norm.size)
        for (p in norm) {
            assertTrue("x=${p.x} out of bounds", p.x in 99.5f..900.5f)
            assertTrue("y=${p.y} out of bounds", p.y in 199.5f..800.5f)
        }
        // Nordul (latitudine mai mare) stă mai sus (y mai mic)
        assertTrue(norm[2].y < norm[0].y)
    }

    @Test fun normalizeRouteReturnsEmptyForFewerThanTwoPoints() {
        assertTrue(RunShareRenderer.normalizeRoute(emptyList(), 0f, 0f, 100f, 100f).isEmpty())
        assertTrue(RunShareRenderer.normalizeRoute(listOf(44.4 to 26.1), 0f, 0f, 100f, 100f).isEmpty())
    }

    @Test fun buildMovieSlidesBuildsIntroMomentsOutroAndSkipsMissingFiles() {
        val dir = Files.createTempDirectory("forja-movie-test").toFile()
        try {
            val photo = File(dir, "p1.jpg").apply { writeText("img") }
            val video = File(dir, "v1.mp4").apply { writeText("vid") }
            val missing = File(dir, "gone.jpg")

            val slides = buildMovieSlides(
                listOf(
                    ActivityMediaEntity(id = 1, activityId = 1, kind = "photo", camera = "back", at = 1000L, file = photo.absolutePath),
                    ActivityMediaEntity(id = 2, activityId = 1, kind = "photo", camera = "back", at = 1500L, file = missing.absolutePath),
                    ActivityMediaEntity(id = 3, activityId = 1, kind = "video", camera = "front", at = 2000L, file = video.absolutePath, durationS = 5)
                )
            )
            assertEquals(4, slides.size)
            assertTrue(slides[0] is MovieSlide.Intro)
            assertTrue(slides[1] is MovieSlide.Photo)
            assertTrue(slides[2] is MovieSlide.Video)
            assertEquals(5000L, slides[2].durationMs)
            assertTrue(slides[3] is MovieSlide.Outro)
        } finally {
            dir.deleteRecursively()
        }
    }
}

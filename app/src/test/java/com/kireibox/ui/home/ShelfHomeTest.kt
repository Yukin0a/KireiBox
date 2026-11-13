package com.kireibox.ui.home

import com.kireibox.data.HomePresentationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ShelfHomeTest {
    @Test fun shelfModesRoundTripAndRouteToTheShelfRenderer() {
        assertEquals(HomePresentationMode.SHELF_LAYERED, HomePresentationMode.fromStored("shelf1"))
        assertEquals(HomePresentationMode.SHELF_REFINED, HomePresentationMode.fromStored("shelf2"))
        assertEquals(HomePresentationMode.SHELF_FILAMENT, HomePresentationMode.fromStored("shelf3"))
        assertEquals("书架1", HomePresentationMode.SHELF_LAYERED.displayName)
        assertEquals("书架2", HomePresentationMode.SHELF_REFINED.displayName)
        for (mode in listOf(HomePresentationMode.SHELF_LAYERED, HomePresentationMode.SHELF_REFINED, HomePresentationMode.SHELF_FILAMENT)) {
            assertEquals(HomeRenderKind.SHELF, HomePresentationPolicy.renderKind(mode, 852f, 1846f, HomeSizeClass.COMPACT))
            assertEquals(HomeRenderKind.SHELF, HomePresentationPolicy.renderKind(mode, 1846f, 852f, HomeSizeClass.WIDE))
        }
    }

    @Test fun theSelectedBookSlidesFullyOutBeforeItTurns() {
        val sel = ShelfMotion.pose(3, 3f, 0f, reducedMotion = true)
        assertEquals(1f, sel.near, 1e-4f)
        assertEquals(1f, sel.turn, 1e-4f)
        assertEquals(ShelfModel.BOOK_D + ShelfModel.PULL, sel.z, 1e-3f)
        // Halfway between two books, a book has started to slide out but has not turned yet.
        val mid = ShelfMotion.pose(3, 3.4f, 0f, reducedMotion = true)
        assertTrue(mid.z > 0f)
        assertEquals(0f, mid.turn, 1e-4f)
        // A turning book is already clear of the row: its rear corner is in front of the spines.
        val turning = ShelfMotion.pose(3, 3.15f, 0f, reducedMotion = true)
        if (turning.turn > 0f) assertTrue(turning.z - ShelfModel.BOOK_D / 2f > ShelfModel.BOOK_D / 2f)
        val far = ShelfMotion.pose(6, 3f, 0f, reducedMotion = true)
        assertEquals(0f, far.z, 1e-4f)
        assertEquals(0f, far.rotY, 1e-4f)
    }

    @Test fun neighboursPartAroundTheSelectedBook() {
        val left = ShelfMotion.pose(2, 3f, 0f, true)
        val right = ShelfMotion.pose(4, 3f, 0f, true)
        assertEquals(2 * ShelfModel.GAP - ShelfModel.PART, left.x, 1e-3f)
        assertEquals(4 * ShelfModel.GAP + ShelfModel.PART, right.x, 1e-3f)
    }

    @Test fun theSelectedJacketFacesTheViewerNearTheMiddleOfTheScreen() {
        val w = 1080f
        val h = 2340f
        val cam = ShelfCamera(w, h, 3f)
        val quads = cam.book(ShelfMotion.pose(3, 3f, 0f, true))
        val cover = quads.cover
        assertNotNull(cover)
        val cx = (cover!!.pts[0] + cover.pts[2] + cover.pts[4] + cover.pts[6]) / 4f
        val cy = (cover.pts[1] + cover.pts[3] + cover.pts[5] + cover.pts[7]) / 4f
        assertTrue("cover centre x $cx", abs(cx - w / 2f) < w * .12f)
        assertTrue("cover centre y $cy", cy > h * .3f && cy < h * .62f)
        // A book standing in the row shows its spine, not its back.
        val standing = cam.book(ShelfMotion.pose(6, 3f, 0f, true))
        assertNotNull(standing.spine)
        assertNull(standing.back)
    }

    @Test fun landscapeMovesTheSceneRightOfTheTitleColumn() {
        val w = 2400f
        val h = 1080f
        val cam = ShelfCamera(w, h, 2f)
        val cover = cam.book(ShelfMotion.pose(2, 2f, 0f, true)).cover!!
        val cx = (cover.pts[0] + cover.pts[2] + cover.pts[4] + cover.pts[6]) / 4f
        val top = minOf(cover.pts[1], cover.pts[3])
        val bottom = maxOf(cover.pts[5], cover.pts[7])
        assertTrue("cover centre x $cx", abs(cx - w * ShelfFrame.LANDSCAPE.centerX) < w * .08f)
        assertTrue("cover fits vertically $top..$bottom", top > 0f && bottom < h)
    }

    @Test fun dragNeedsAFifthOfTheScreenPerBookAndFlingsScaleWithSpeed() {
        val unit = 1080f / ShelfModel.DESIGN_WIDTH
        val per = ShelfFeel.pxPerBook(1080f, unit)
        assertTrue("px per book $per", per >= 1080f * .2f)
        // A gentle release keeps to the nearest book or one more; a hard flick goes several, capped at 8.
        assertTrue(abs(ShelfFeel.flingBooks(-800f, per)) < 1f)
        assertTrue(ShelfFeel.flingBooks(-6000f, per) > 3f)
        assertEquals(8f, ShelfFeel.flingBooks(-100_000f, per), 0f)
        assertTrue(ShelfFeel.flingBooks(6000f, per) < 0f)
    }

    @Test fun scrubberMapsTheWholeWidthOntoTheLibrary() {
        assertEquals(0, ShelfFeel.scrubIndex(0f, 300f, 33))
        assertEquals(32, ShelfFeel.scrubIndex(300f, 300f, 33))
        assertEquals(16, ShelfFeel.scrubIndex(150f, 300f, 33))
        assertEquals(0, ShelfFeel.scrubIndex(-20f, 300f, 33))
        assertEquals(0, ShelfFeel.scrubIndex(100f, 300f, 1))
    }

    @Test fun portraitSceneSitsAboveTheMiddle() {
        val w = 1080f
        val h = 2400f
        val cover = ShelfCamera(w, h, 3f).book(ShelfMotion.pose(3, 3f, 0f, true)).cover!!
        val cy = (cover.pts[1] + cover.pts[3] + cover.pts[5] + cover.pts[7]) / 4f
        assertTrue("cover centre y ${cy / h}", cy / h in .38f..0.48f)
    }

    @Test fun quadHitTestIsInsideOnly() {
        val q = ShelfQuad(floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 10f), 0f, 1f)
        assertTrue(q.signedArea() > 0f)
        assertTrue(q.contains(5f, 5f))
        assertTrue(!q.contains(15f, 5f))
    }

    @Test fun longTitlesEndWithAVerticalEllipsis() {
        assertEquals(listOf("春", "色"), ShelfText.fitVertical("春色", 4))
        val fit = ShelfText.fitVertical("九次九日九重色", 4)
        assertEquals(4, fit.size)
        assertEquals(ShelfText.VERTICAL_ELLIPSIS, fit.last())
        assertEquals(emptyList<String>(), ShelfText.fitVertical("abc", 0))
    }

    @Test fun playLabelsPickHoursOrMinutes() {
        assertEquals("12" to "小时", ShelfPlayLabels.number(12 * 3_600_000L + 5_000L))
        assertEquals("45" to "分钟", ShelfPlayLabels.number(45 * 60_000L))
        assertEquals("0" to "小时", ShelfPlayLabels.number(0L))
    }

    @Test fun paletteFindsAVibrantAndAMutedSwatch() {
        // Half saturated blue, half greyish blue.
        val px = IntArray(400) { if (it < 200) 0xFF2A6FD8.toInt() else 0xFF7C8594.toInt() }
        val sw = ShelfPalette.extract(px)
        val v = ShelfPalette.rgbToHsl((sw.vibrant shr 16) and 0xFF, (sw.vibrant shr 8) and 0xFF, sw.vibrant and 0xFF)
        assertTrue("vibrant is saturated", v[1] > .5f)
        assertTrue("vibrant is blue", v[0] > .55f && v[0] < .7f)
        val m = ShelfPalette.rgbToHsl((sw.muted shr 16) and 0xFF, (sw.muted shr 8) and 0xFF, sw.muted and 0xFF)
        assertTrue("muted is muted", m[1] <= .4f)
        assertEquals(ShelfPalette.DEFAULT, ShelfPalette.extract(IntArray(0)))
    }
}

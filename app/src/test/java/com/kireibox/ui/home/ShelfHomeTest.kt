package com.kireibox.ui.home

import com.kireibox.data.HomePresentationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ShelfHomeTest {
    @Test fun studioFramingKeepsTheSelectedCoverCentredAndTappableInBothOrientations() {
        for ((w, h) in listOf(1080f to 2400f, 2400f to 1080f, 1600f to 2560f)) {
            val frame = ShelfFrame.forView(w, h, studio = true)
            val cam = ShelfCamera(w, h, 3f, frame)
            val cover = cam.book(ShelfMotion.pose(3, 3f, 0f, true, studio = true)).cover!!
            val cx = cover.pts.filterIndexed { i, _ -> i % 2 == 0 }.average().toFloat()
            val cy = cover.pts.filterIndexed { i, _ -> i % 2 == 1 }.average().toFloat()
            assertTrue(cover.contains(cx, cy))
            assertTrue(abs(cx - w * frame.centerX) < w * .12f)
            assertTrue(cover.pts.all { it.isFinite() })
            for (i in 0 until 4) {
                assertTrue(cover.pts[i * 2] in 0f..w)
                assertTrue(cover.pts[i * 2 + 1] in 0f..h)
            }
        }
    }

    @Test fun studioReducedMotionStaysStillAndTheAnimatedBookRemainsClearOfItsNeighbours() {
        val fixed = ShelfMotion.pose(3, 3f, 0f, true, studio = true)
        assertEquals(fixed, ShelfMotion.pose(3, 3f, 99f, true, studio = true))
        repeat(240) { tick ->
            val pose = ShelfMotion.pose(3, 3f, tick / 12f, false, studio = true)
            assertTrue(abs(pose.y - fixed.y) < .6f)
            assertTrue(abs(pose.rotY - fixed.rotY) < .8f)
            assertTrue(pose.z - ShelfModel.BOOK_D / 2f > ShelfModel.BOOK_D / 2f)
        }
    }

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
        // Standing books are only a hair out of line.
        assertTrue(abs(far.z) < 2f)
        assertTrue(abs(far.rotY) < 1f)
    }

    @Test fun aBookLeavesTheRowStraightOutSoItNeverCutsThroughANeighbour() {
        // Sweep the scroll position and check every book that still overlaps the row in depth sits
        // between its neighbours, apart from the parting slide.
        var p = 2f
        while (p <= 4f) {
            for (i in 1..5) {
                val pose = ShelfMotion.pose(i, p, 0f, true)
                val stillInRow = pose.z - ShelfModel.BOOK_D / 2f < ShelfModel.BOOK_D / 2f
                if (!stillInRow) continue
                val slot = i * ShelfModel.GAP + (i - p).coerceIn(-1f, 1f) * ShelfModel.PART
                assertEquals("book $i at $p", slot, pose.x, 1e-3f)
                assertEquals("book $i at $p turns only once clear", 0f, pose.turn, 1e-4f)
            }
            p += .01f
        }
    }

    @Test fun neighboursTipIntoTheGapAndSlowFlicksKeepBooksIn() {
        assertTrue(ShelfMotion.pose(2, 3f, 0f, true).lean > 0f)
        assertTrue(ShelfMotion.pose(4, 3f, 0f, true).lean < 0f)
        assertEquals(0f, ShelfMotion.pose(3, 3f, 0f, true).lean, 0f)
        // With the focus down (a fast flick) the nearest book only peeks out and does not turn.
        val quick = ShelfMotion.pose(3, 3f, 0f, true, focus = .3f)
        assertEquals(0f, quick.turn, 1e-4f)
        assertTrue(quick.z < ShelfModel.BOOK_D)
        assertEquals(1f, ShelfFeel.focusFor(0f), 1e-4f)
        assertTrue(ShelfFeel.focusFor(12f) < .4f)
    }

    @Test fun theScrollSpringFeelsTheSameAtAnyRefreshRateAndDoesNotOvershoot() {
        fun settle(hz: Int): Pair<Float, Float> {
            val s = ShelfScroll(0f)
            s.target = 1
            var peak = 0f
            var at = 0f
            repeat(hz / 4) { s.step(1f / hz, false) }
            at = s.pos
            repeat(hz * 2) {
                s.step(1f / hz, false)
                peak = maxOf(peak, s.pos)
            }
            return at to peak
        }
        val (a60, p60) = settle(60)
        val (a120, p120) = settle(120)
        assertEquals(a60, a120, .01f)
        assertTrue("overshoot $p60", p60 < 1.01f)
        assertTrue("overshoot $p120", p120 < 1.01f)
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

    @Test fun surfaceMapsHoldUnitNormalsAndTile() {
        for (map in listOf(ShelfSurfaces.jacket(64), ShelfSurfaces.paper(64))) {
            var bumpy = 0
            for (c in map) {
                val nx = ((c shr 16) and 0xFF) / 127.5f - 1f
                val ny = ((c shr 8) and 0xFF) / 127.5f - 1f
                val nz = (c and 0xFF) / 127.5f - 1f
                val len = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
                assertEquals(1f, len, .03f)
                assertTrue(nz > 0f)
                if (abs(nx) > .05f || abs(ny) > .05f) bumpy++
            }
            assertTrue("visible texture", bumpy > map.size / 3)
        }
    }

    @Test fun aBookSlidingOutIsDrawnBehindTheNeighbourThatStillHidesPartOfIt() {
        val w = 1080f
        val h = 2400f
        // Through every step of a pull-out and a push-in, the book's left neighbour (nearer the
        // eye, which looks along the row from the left) must be drawn after it while the book is
        // still partly between its neighbours, and its right neighbour before it.
        for (step in 0..40) {
            val pos = 3f + step / 40f * .5f
            val cam = ShelfCamera(w, h, pos)
            val poses = (0..6).associateWith { ShelfMotion.pose(it, pos, 0f, true) }
            val items = poses.map { (i, p) -> i to cam.book(p) }.toMutableList()
            items.shuffle(java.util.Random(step.toLong()))
            ShelfDrawOrder().sort(items, poses, cam.eyeTrack)
            val order = items.map { it.first }
            for (i in 1..6) {
                val book = poses.getValue(i)
                val left = poses.getValue(i - 1)
                // Still overlapping its left neighbour in depth: the neighbour comes later.
                if (book.z - ShelfModel.BOOK_D / 2f < left.z + ShelfModel.BOOK_D / 2f - 1f && book.turn < .01f && left.turn < .01f) {
                    assertTrue("pos=$pos: book $i must be drawn before ${i - 1}, got $order", order.indexOf(i) < order.indexOf(i - 1))
                }
            }
        }
    }

    @Test fun spineLabelUvSitsAboveTheObi() {
        for (v in ShelfVariant.entries) {
            val r = ShelfSpineLayout.labelUv(v)
            assertTrue(r[0] >= 0f && r[2] <= 1f && r[0] < r[2])
            assertTrue(r[1] > 0f && r[3] < 1f - ShelfModel.OBI_FRACTION + .01f)
        }
    }
}

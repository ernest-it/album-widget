package com.albumwidget.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CropMathTest {
    private val screens = listOf(1080f to 1900f, 1080f to 2100f, 1440f to 2700f, 1344f to 2600f, 720f to 1280f)
    private val photos = listOf(1600 to 1200, 1200 to 1600, 1600 to 900, 900 to 1600, 1600 to 1067, 1067 to 1600, 1600 to 1600, 1600 to 400)
    private val shapes = listOf(1f, 0.95f, 1.2f, 0.8f, 2.13f, 0.4f, 2.5f)

    private fun check(crop: Crop) {
        assertTrue("$crop", crop.left >= 0f && crop.top >= 0f && crop.width > 0f && crop.height > 0f)
        assertTrue("$crop", crop.left + crop.width <= 1.0001f && crop.top + crop.height <= 1.0001f)
    }

    @Test
    fun everyPhotoShapeOpensAndMovesWithoutLeavingThePhoto() {
        for ((w, h) in screens) for ((pw, ph) in photos) for (shape in shapes) for (margin in listOf(36f, 63f, 84f)) {
            val math = CropMath(pw, ph)
            math.layout(w, h, margin, shape, null)
            check(math.crop())
            for ((dx, dy) in listOf(5000f to 0f, -5000f to 0f, 0f to 5000f, 0f to -5000f, 3.3f to -7.7f)) {
                math.pan(dx, dy)
                check(math.crop())
            }
            for (factor in listOf(1.37f, 3f, 100f, 0.5f, 0.001f, 0f, Float.NaN)) {
                math.zoom(factor, w / 3, h / 4)
                check(math.crop())
                math.pan(-9999f, 9999f)
                check(math.crop())
            }
            // Reopening a saved crop shows the same area again.
            math.reset()
            math.zoom(2f, w / 2, h / 2)
            math.pan(40f, -25f)
            val saved = math.crop()
            val reopened = CropMath(pw, ph).apply { layout(w, h, margin, shape, saved) }.crop()
            assertEquals(saved.left, reopened.left, 0.01f)
            assertEquals(saved.top, reopened.top, 0.01f)
            assertEquals(saved.width, reopened.width, 0.01f)
            assertEquals(saved.height, reopened.height, 0.01f)
        }
    }

    @Test
    fun aWidePhotoSlidesSidewaysAndATallPhotoSlidesUpAndDown() {
        val wide = CropMath(1600, 1200).apply { layout(1080f, 1900f, 63f, 1f, null) }
        val before = wide.crop()
        wide.pan(-200f, -200f)
        assertTrue(wide.crop().left > before.left)
        assertEquals(before.top, wide.crop().top, 0.0001f)

        val tall = CropMath(1200, 1600).apply { layout(1080f, 1900f, 63f, 1f, null) }
        val start = tall.crop()
        tall.pan(-200f, -200f)
        assertTrue(tall.crop().top > start.top)
        assertEquals(start.left, tall.crop().left, 0.0001f)
    }
}

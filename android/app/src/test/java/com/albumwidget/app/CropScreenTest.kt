package com.albumwidget.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Runs the real crop screen on a simulated phone, with photos read from local files. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class CropScreenTest {
    private val app: Context = ApplicationProvider.getApplicationContext()

    /** Saves a picture where the app will look for each size it asks for. */
    private fun photoFile(name: String, w: Int, h: Int): Photo {
        val base = File(app.cacheDir, "$name.jpg")
        for (px in listOf(1000, 1333, 1600, 2000, 2400)) {
            val scale = px.toFloat() / maxOf(w, h)
            val bitmap = Bitmap.createBitmap((w * scale).toInt(), (h * scale).toInt(), Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(40, 120, 200))
            File("${base.path}=w$px-h$px").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        }
        return Photo("AF1Qip$name", "file://${base.path}", w, h)
    }

    private fun <T : View> find(root: View, type: Class<T>): T? {
        if (type.isInstance(root)) return type.cast(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) find(root.getChildAt(i), type)?.let { return it }
        return null
    }

    private fun button(root: View, label: String): Button? {
        if (root is Button && root.text.toString().equals(label, ignoreCase = true)) return root
        if (root is ViewGroup) for (i in 0 until root.childCount) button(root.getChildAt(i), label)?.let { return it }
        return null
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            if (check()) return
            Thread.sleep(25)
        }
        throw AssertionError("Timed out waiting for $what")
    }

    private fun touch(view: View, action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, y, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun cropOnePhoto(index: Int) {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val pager = find(content, androidx.viewpager2.widget.ViewPager2::class.java)
        assertNotNull("viewer should be showing", pager)
        pager!!.setCurrentItem(index, false)
        shadowOf(Looper.getMainLooper()).idle()

        MainActivity::class.java.getDeclaredMethod("showCrop").apply { isAccessible = true }.invoke(activity)
        waitFor("the crop screen") { find(content, CropView::class.java) != null }
        val cropView = find(content, CropView::class.java)!!

        // Lay the screen out and draw it, as the phone would.
        val root = activity.window.decorView
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1080, 2400)
        assertTrue("crop view has a size", cropView.width > 0 && cropView.height > 0)
        val canvas = Canvas(Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888))
        root.draw(canvas)

        val cx = cropView.width / 2f
        val cy = cropView.height / 2f
        touch(cropView, MotionEvent.ACTION_DOWN, cx, cy)
        touch(cropView, MotionEvent.ACTION_MOVE, cx - 300, cy - 300)
        touch(cropView, MotionEvent.ACTION_MOVE, cx + 600, cy + 600)
        touch(cropView, MotionEvent.ACTION_UP, cx + 600, cy + 600)
        root.draw(canvas)

        button(content, "Done")!!.performClick()
        waitFor("the album to come back") { find(content, androidx.viewpager2.widget.ViewPager2::class.java) != null }
        val saved = CropStore(app).get(AlbumRepo(app).photos[index].id)
        assertNotNull("crop should be saved", saved)
        // The widget picture is made in the background; give it time to finish or fail loudly.
        val picture = File(app.filesDir, "widget.jpg")
        waitFor("the widget picture") { picture.exists() && picture.length() > 0 }
        activity.finish()
    }

    @Test
    fun croppingWideTallAndSquarePhotosWorks() {
        val photos = listOf(
            photoFile("wide", 4000, 3000), photoFile("tall", 3000, 4000),
            photoFile("square", 3000, 3000), photoFile("pano", 4000, 1800))
        val json = JSONArray()
        for (p in photos) json.put(JSONObject().put("id", p.id).put("url", p.url).put("w", p.width).put("h", p.height))
        File(app.filesDir, "photos.json").writeText(json.toString())
        app.getSharedPreferences("album", Context.MODE_PRIVATE).edit()
            .putString("albumUrl", "https://photos.app.goo.gl/test").commit()
        for (index in photos.indices) cropOnePhoto(index)
    }
}

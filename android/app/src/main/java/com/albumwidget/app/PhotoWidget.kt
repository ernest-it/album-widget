package com.albumwidget.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.RemoteViews
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.coroutines.coroutineContext

class PhotoWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WidgetUpdater.push(context)
    }
}

object WidgetUpdater {
    private const val MAX_PX = 1000
    private const val MAX_FETCH_PX = 2400
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private fun imageFile(context: Context) = File(context.filesDir, "widget.jpg")

    /** Makes [photo] the widget's picture. Only the most recent request wins. */
    fun show(context: Context, photo: Photo) {
        val app = context.applicationContext
        job?.cancel()
        job = scope.launch { runCatching { render(app, photo) } }
    }

    /** Downloads [photo] and draws it on the widget, finishing before it returns. */
    suspend fun render(context: Context, photo: Photo) {
        val app = context.applicationContext
        val crop = CropStore(app).get(photo.id)
        // A cropped photo is fetched larger, so the part that is kept stays sharp.
        val px = if (crop == null) MAX_PX
        else (MAX_PX / maxOf(crop.width, crop.height, 0.01f)).toInt().coerceAtMost(MAX_FETCH_PX)
        val request = ImageRequest.Builder(app)
            .data(photo.sized(px))
            .size(px)
            .allowHardware(false)
            .build()
        val whole = (app.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap ?: return
        coroutineContext.ensureActive()
        val bitmap = if (crop == null) whole else cut(whole, crop)
        val tmp = File(app.filesDir, "widget.tmp")
        tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        coroutineContext.ensureActive()
        tmp.renameTo(imageFile(app))
        push(app)
    }

    private fun cut(whole: Bitmap, crop: Crop): Bitmap {
        val x = (crop.left * whole.width).toInt().coerceIn(0, whole.width - 1)
        val y = (crop.top * whole.height).toInt().coerceIn(0, whole.height - 1)
        val w = (crop.width * whole.width).toInt().coerceIn(1, whole.width - x)
        val h = (crop.height * whole.height).toInt().coerceIn(1, whole.height - y)
        return Bitmap.createBitmap(whole, x, y, w, h)
    }

    /** Width divided by height of the widget on the home screen, or 1 if none is placed. */
    fun aspect(context: Context): Float {
        val manager = AppWidgetManager.getInstance(context)
        val id = manager.getAppWidgetIds(ComponentName(context, PhotoWidget::class.java)).firstOrNull() ?: return 1f
        val options = manager.getAppWidgetOptions(id)
        // In portrait a widget is its minimum width by its maximum height.
        val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        return if (w > 0 && h > 0) (w.toFloat() / h).coerceIn(0.4f, 2.5f) else 1f
    }

    fun clear(context: Context) {
        job?.cancel()
        imageFile(context).delete()
        push(context)
    }

    /** Redraws every placed widget from the saved picture. */
    fun push(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, PhotoWidget::class.java))
        if (ids.isEmpty()) return

        val views = RemoteViews(context.packageName, R.layout.widget)
        val file = imageFile(context)
        val bitmap = if (file.exists()) BitmapFactory.decodeFile(file.path) else null
        if (bitmap != null) {
            views.setImageViewBitmap(R.id.image, bitmap)
            views.setViewVisibility(R.id.image, View.VISIBLE)
            views.setViewVisibility(R.id.hint, View.GONE)
        } else {
            views.setViewVisibility(R.id.image, View.GONE)
            views.setViewVisibility(R.id.hint, View.VISIBLE)
        }
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        views.setOnClickPendingIntent(android.R.id.background, open)
        manager.updateAppWidget(ids, views)
    }
}

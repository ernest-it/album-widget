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

class PhotoWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WidgetUpdater.push(context)
    }
}

object WidgetUpdater {
    private const val MAX_PX = 1000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private fun imageFile(context: Context) = File(context.filesDir, "widget.jpg")

    /** Makes [photo] the widget's picture. Only the most recent request wins. */
    fun show(context: Context, photo: Photo) {
        val app = context.applicationContext
        job?.cancel()
        job = scope.launch {
            val request = ImageRequest.Builder(app)
                .data(photo.sized(MAX_PX))
                .size(MAX_PX)
                .allowHardware(false)
                .build()
            val bitmap = (app.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
                ?: return@launch
            ensureActive()
            val tmp = File(app.filesDir, "widget.tmp")
            tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            ensureActive()
            tmp.renameTo(imageFile(app))
            push(app)
        }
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

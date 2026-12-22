package com.albumwidget.app

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File

/** Keeps a note of what went wrong if the app ever closes by itself, to show on the next launch. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                crashFile(this).writeText(
                    "Album Widget ${version(this)}, Android ${Build.VERSION.RELEASE}\n" +
                        Log.getStackTraceString(error)
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        fun crashFile(context: Context) = File(context.filesDir, "crash.txt")

        fun version(context: Context): String =
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
                .getOrNull() ?: "?"
    }
}

package com.albumwidget.app

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil.imageLoader
import coil.load
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var repo: AlbumRepo
    private lateinit var crops: CropStore
    /** While the crop screen is up, the back button returns to the album. */
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            isEnabled = false
            showViewer()
        }
    }
    private var pager: ViewPager2? = null
    private var counter: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = AlbumRepo(this)
        crops = CropStore(this)
        onBackPressedDispatcher.addCallback(this, back)
        SyncJob.schedule(this, repo.syncHours)
        if (repo.albumUrl == null || repo.photos.isEmpty()) showSetup() else showViewer()
        showLastCrash()
    }

    /** If the app closed by itself last time, shows what went wrong so it can be passed on. */
    private fun showLastCrash() {
        val file = App.crashFile(this)
        val report = runCatching { file.readText() }.getOrNull()?.take(6000) ?: return
        file.delete()
        AlertDialog.Builder(this)
            .setTitle("The app closed unexpectedly last time")
            .setMessage("Tap Copy and paste this to whoever is fixing the app.\n\n$report")
            .setPositiveButton("Copy") { _, _ ->
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("Album Widget error", report))
                toast("Copied")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onStart() {
        super.onStart()
        // Every time the app comes to the front, pick up whatever changed in the album.
        if (pager != null) refreshAlbum(silent = true)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    // ---- First run: paste the album's share link ----

    private fun showSetup() {
        pager = null
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), dp(28), dp(28), dp(28))
        }
        val title = TextView(this).apply {
            text = "Choose your album"
            textSize = 26f
            setTextColor(Color.WHITE)
        }
        val steps = TextView(this).apply {
            text = "1. Open the album in Google Photos\n2. Tap Share, then Create link\n3. Copy the link and paste it here"
            textSize = 16f
            setTextColor(0xFFBBBBBB.toInt())
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(12), 0, dp(20))
        }
        val input = EditText(this).apply {
            hint = "https://photos.app.goo.gl/..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF777777.toInt())
        }
        val error = TextView(this).apply {
            setTextColor(0xFFFF8A80.toInt())
            textSize = 14f
            setPadding(0, dp(8), 0, dp(8))
        }
        val button = Button(this).apply { text = "Load album" }
        val progress = ProgressBar(this).apply { visibility = View.GONE }

        button.setOnClickListener {
            val link = input.text.toString()
            error.text = ""
            button.isEnabled = false
            progress.visibility = View.VISIBLE
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { repo.sync(link) } }
                progress.visibility = View.GONE
                button.isEnabled = true
                result.fold(
                    onSuccess = { showViewer() },
                    onFailure = {
                        error.text = if (it is AlbumException) it.message
                        else "Couldn't reach Google Photos. Check your connection and try again."
                    }
                )
            }
        }

        column.addView(title)
        column.addView(steps)
        column.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(error)
        column.addView(button, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(progress, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(16)
        })
        // Insets go on a wrapper: fitsSystemWindows would replace the column's own padding.
        setContentView(FrameLayout(this).apply {
            fitsSystemWindows = true
            addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        })
    }

    // ---- The album: swipe through, and the widget follows ----

    private fun showViewer() {
        val root = FrameLayout(this)
        val adapter = PhotoAdapter(repo.photos) { showMenu() }
        val pager = ViewPager2(this).apply {
            this.adapter = adapter
            offscreenPageLimit = 1
            setCurrentItem(repo.currentIndex(), false)
        }
        val counter = TextView(this).apply {
            setTextColor(0xCCFFFFFF.toInt())
            textSize = 13f
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
            setPadding(0, 0, 0, dp(28))
        }
        this.pager = pager
        this.counter = counter

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = landOn(position)
        })

        root.addView(pager, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(counter, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        })
        setContentView(root)
        landOn(pager.currentItem)
    }

    /** Remembers the photo the user is on and puts it on the widget. */
    private fun landOn(position: Int) {
        val photo = repo.photos.getOrNull(position) ?: return
        repo.setCurrent(position)
        counter?.text = "${position + 1} / ${repo.photos.size}"
        WidgetUpdater.show(this, photo)
    }

    private fun refreshAlbum(silent: Boolean) {
        val link = repo.albumUrl ?: return
        val before = repo.photos
        lifecycleScope.launch {
            // If Google can't be reached, still show what a background check saved earlier.
            val (after, reached) = withContext(Dispatchers.IO) {
                runCatching { repo.sync(link) to true }.getOrElse { repo.reload() to false }
            }
            if (pager == null) return@launch
            when {
                after != before && after.isNotEmpty() -> showViewer()
                silent -> Unit
                reached -> toast("Album is up to date")
                else -> toast("Couldn't refresh the album")
            }
        }
    }

    private fun showMenu() {
        AlertDialog.Builder(this)
            .setTitle("${repo.albumTitle ?: "Album"}  ·  v${App.version(this)}")
            .setItems(
                arrayOf(
                    "Crop for widget",
                    "Refresh album",
                    "Check for new photos: ${syncLabel(repo.syncHours)}",
                    "Change album",
                )
            ) { _, which ->
                when (which) {
                    0 -> showCrop()
                    1 -> refreshAlbum(silent = false)
                    2 -> showSyncSetting()
                    else -> {
                        repo.clear()
                        crops.clear()
                        WidgetUpdater.clear(this)
                        showSetup()
                    }
                }
            }
            .show()
    }

    // ---- Setting: how often new album photos are sent to the app and widget ----

    private val syncChoices = intArrayOf(0, 1, 6, 24)

    private fun syncLabel(hours: Int) = when (hours) {
        0 -> "Off"
        1 -> "Every hour"
        24 -> "Once a day"
        else -> "Every $hours hours"
    }

    private fun showSyncSetting() {
        AlertDialog.Builder(this)
            .setTitle("Check for new photos")
            .setSingleChoiceItems(
                syncChoices.map { syncLabel(it) }.toTypedArray(),
                syncChoices.indexOf(repo.syncHours)
            ) { dialog, which ->
                repo.syncHours = syncChoices[which]
                SyncJob.schedule(this, repo.syncHours)
                dialog.dismiss()
                toast(
                    if (repo.syncHours == 0) "New photos show up when you open the app"
                    else "New photos will show up on the widget by themselves"
                )
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- Crop: choose which part of this photo the widget shows ----

    private fun showCrop() {
        val photo = repo.photos.getOrNull(pager?.currentItem ?: return) ?: return
        lifecycleScope.launch {
            val request = ImageRequest.Builder(this@MainActivity)
                .data(photo.sized(1600))
                .allowHardware(false)
                .build()
            val bitmap = (imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
            if (bitmap == null) {
                toast("Couldn't load the photo")
                return@launch
            }
            if (pager == null) return@launch
            showCropScreen(photo, bitmap)
        }
    }

    private fun showCropScreen(photo: Photo, bitmap: Bitmap) {
        pager = null
        val cropView = CropView(this, bitmap, WidgetUpdater.aspect(this), crops.get(photo.id))
        val hint = TextView(this).apply {
            text = "Drag and pinch to choose what the widget shows.\nThe photo itself isn't changed."
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFFBBBBBB.toInt())
            setPadding(dp(16), dp(12), dp(16), 0)
        }
        fun close(save: () -> Unit) {
            save()
            back.isEnabled = false
            showViewer()
        }
        back.isEnabled = true
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }
        fun barButton(label: String, action: () -> Unit) {
            val button = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
                text = label
                setOnClickListener { action() }
            }
            bar.addView(button, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        barButton("Cancel") { close {} }
        barButton("Whole photo") { close { crops.set(photo.id, null) } }
        barButton("Done") { close { crops.set(photo.id, cropView.crop()) } }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(hint, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(cropView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        setContentView(column)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}

private class PhotoAdapter(
    private val photos: List<Photo>,
    private val onLongPress: () -> Unit,
) : RecyclerView.Adapter<PhotoAdapter.Holder>() {

    class Holder(val image: ImageView) : RecyclerView.ViewHolder(image)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val image = ImageView(parent.context).apply {
            layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setOnLongClickListener { onLongPress(); true }
        }
        return Holder(image)
    }

    override fun getItemCount() = photos.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.image.load(photos[position].sized(1600)) { crossfade(true) }
    }
}

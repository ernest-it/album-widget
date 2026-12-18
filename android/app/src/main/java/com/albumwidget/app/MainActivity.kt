package com.albumwidget.app

import android.app.AlertDialog
import android.graphics.Color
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
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var repo: AlbumRepo
    private var pager: ViewPager2? = null
    private var counter: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = AlbumRepo(this)
        if (repo.albumUrl == null || repo.photos.isEmpty()) showSetup() else showViewer(refresh = true)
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
                    onSuccess = { showViewer(refresh = false) },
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

    private fun showViewer(refresh: Boolean) {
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

        if (refresh) refreshAlbum(silent = true)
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
            val result = withContext(Dispatchers.IO) { runCatching { repo.sync(link) } }
            val after = result.getOrNull()
            when {
                after == null -> if (!silent) toast("Couldn't refresh the album")
                after != before -> showViewer(refresh = false)
                !silent -> toast("Album is up to date")
            }
        }
    }

    private fun showMenu() {
        AlertDialog.Builder(this)
            .setTitle(repo.albumTitle ?: "Album")
            .setItems(arrayOf("Refresh album", "Change album")) { _, which ->
                if (which == 0) {
                    refreshAlbum(silent = false)
                } else {
                    repo.clear()
                    WidgetUpdater.clear(this)
                    showSetup()
                }
            }
            .show()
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

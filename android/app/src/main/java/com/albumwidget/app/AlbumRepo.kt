package com.albumwidget.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class Photo(val id: String, val url: String, val width: Int, val height: Int) {
    /** Google serves any size when a size suffix is appended to the base link. */
    fun sized(maxPx: Int) = "$url=w$maxPx-h$maxPx"
}

class AlbumException(message: String) : IOException(message)

/** Stores the album link, its photo list, and which photo the user last landed on. */
class AlbumRepo(context: Context) {
    private val prefs = context.getSharedPreferences("album", Context.MODE_PRIVATE)
    private val listFile = File(context.filesDir, "photos.json")

    val albumUrl: String? get() = prefs.getString("albumUrl", null)
    val albumTitle: String? get() = prefs.getString("albumTitle", null)

    /** How often to look for new photos in the background, in hours. 0 turns it off. */
    var syncHours: Int
        get() = prefs.getInt("syncHours", 1)
        set(value) = prefs.edit().putInt("syncHours", value).apply()

    var photos: List<Photo> = readList()
        private set

    /** Picks up a photo list that a background check saved since this was created. */
    fun reload(): List<Photo> {
        photos = readList()
        return photos
    }

    fun currentIndex(): Int {
        if (photos.isEmpty()) return 0
        val id = prefs.getString("currentId", null)
        val byId = photos.indexOfFirst { it.id == id }
        if (byId >= 0) return byId
        return prefs.getInt("currentIndex", 0).coerceIn(0, photos.size - 1)
    }

    fun setCurrent(index: Int) {
        val photo = photos.getOrNull(index) ?: return
        prefs.edit().putString("currentId", photo.id).putInt("currentIndex", index).apply()
    }

    fun clear() {
        prefs.edit().remove("albumUrl").remove("albumTitle").remove("currentId").remove("currentIndex").apply()
        listFile.delete()
        photos = emptyList()
    }

    /** Downloads the shared album page and saves its photo list. Call off the main thread. */
    fun sync(link: String): List<Photo> {
        val url = normalize(link)
        val html = download(url)
        val found = parse(html)
        if (found.isEmpty()) {
            throw AlbumException("No photos found. Check that link sharing is turned on for this album.")
        }
        val title = TITLE.find(html)?.groupValues?.get(1)?.trim()
        val json = JSONArray()
        for (p in found) {
            json.put(JSONObject().put("id", p.id).put("url", p.url).put("w", p.width).put("h", p.height))
        }
        listFile.writeText(json.toString())
        prefs.edit().putString("albumUrl", url).putString("albumTitle", title).apply()
        photos = found
        return found
    }

    private fun readList(): List<Photo> = try {
        val json = JSONArray(listFile.readText())
        List(json.length()) {
            val o = json.getJSONObject(it)
            Photo(o.getString("id"), o.getString("url"), o.getInt("w"), o.getInt("h"))
        }
    } catch (e: Exception) {
        emptyList()
    }

    companion object {
        private val ITEM = Regex("""\["(AF1Qip[\w-]+)",\["(https://lh3\.googleusercontent\.com/[\w/-]+)",(\d+),(\d+)""")
        private val TITLE = Regex("""<title>(.*?)(?: - Google Photos)?</title>""")
        private val LINK = Regex("""https://(photos\.app\.goo\.gl|photos\.google\.com)/\S+""")

        fun normalize(input: String): String {
            // People often paste the whole "Check out this album: <link>" share text.
            return LINK.find(input.trim())?.value
                ?: throw AlbumException("That doesn't look like a Google Photos share link.")
        }

        fun parse(html: String): List<Photo> {
            val seen = LinkedHashMap<String, Photo>()
            for (m in ITEM.findAll(html)) {
                val (id, url, w, h) = m.destructured
                seen.getOrPut(id) { Photo(id, url, w.toInt(), h.toInt()) }
            }
            return seen.values.toList()
        }

        private fun download(url: String): String {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36"
                )
                val code = conn.responseCode
                if (code == 404) throw AlbumException("Album not found. The link may have been turned off.")
                if (code != 200) throw AlbumException("Google Photos returned an error ($code).")
                return conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
    }
}

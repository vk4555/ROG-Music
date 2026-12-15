package com.roghub.music

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class Track(val title: String, val artist: String, val videoId: String, val duration: String = "", val directUrl: String = "")

class MainActivity : AppCompatActivity() {
    private var controller: MediaController? = null
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val tracks = mutableListOf<Track>()
    private var currentIndex = -1
    private var isLoopOne = false
    private var isShuffle = false
    private var tapCount = 0
    private var lastTapTime = 0L

    private lateinit var adapter: ArrayAdapter<Track>
    private lateinit var statusText: TextView
    private lateinit var nowPlayingText: TextView
    private lateinit var nowArtistText: TextView
    private lateinit var playPauseBtn: Button
    private lateinit var musicSeekBar: SeekBar
    private lateinit var timeCurrent: TextView
    private lateinit var timeTotal: TextView
    private lateinit var announcementBanner: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("rog_music_admin", Context.MODE_PRIVATE) }

    private val defaultNodes = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://api.piped.yt",
        "https://pipedapi.tokhmi.xyz"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val searchInput = findViewById<EditText>(R.id.searchInput)
        val searchBtn = findViewById<Button>(R.id.searchBtn)
        val songList = findViewById<ListView>(R.id.songList)
        val prevBtn = findViewById<Button>(R.id.prevBtn)
        val nextBtn = findViewById<Button>(R.id.nextBtn)
        val loopBtn = findViewById<Button>(R.id.loopBtn)
        val shuffleBtn = findViewById<Button>(R.id.shuffleBtn)
        val likeCurrentBtn = findViewById<Button>(R.id.likeCurrentBtn)
        val likedTabBtn = findViewById<TextView>(R.id.likedTabBtn)
        val brandHeaderTrigger = findViewById<LinearLayout>(R.id.brandHeaderTrigger)

        statusText = findViewById(R.id.statusText)
        nowPlayingText = findViewById(R.id.nowPlayingText)
        nowArtistText = findViewById(R.id.nowArtistText)
        playPauseBtn = findViewById(R.id.playPauseBtn)
        musicSeekBar = findViewById(R.id.musicSeekBar)
        timeCurrent = findViewById(R.id.timeCurrent)
        timeTotal = findViewById(R.id.timeTotal)
        announcementBanner = findViewById(R.id.announcementBanner)

        applyAdminSettings()
        setupMoodChips()

        // Custom Styled List Adapter
        adapter = object : ArrayAdapter<Track>(this, android.R.layout.simple_list_item_2, android.R.id.text1, tracks) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent)
                view.setBackgroundResource(R.drawable.bg_card_neon)
                view.setPadding(28, 22, 28, 22)
                val t1 = view.findViewById<TextView>(android.R.id.text1)
                val t2 = view.findViewById<TextView>(android.R.id.text2)
                val item = tracks[position]
                t1.text = if (position == currentIndex) "🔊 ${item.title}" else "🎵 ${item.title}"
                t1.setTextColor(if (position == currentIndex) Color.parseColor("#00F0FF") else Color.WHITE)
                t1.textSize = 14f
                t2.text = "${item.artist}  •  ${item.duration}"
                t2.setTextColor(Color.parseColor("#94A3B8"))
                t2.textSize = 12f
                return view
            }
        }
        songList.adapter = adapter

        // Connect MediaSession Background Service
        val sessionToken = SessionToken(this, ComponentName(this, MusicPlaybackService::class.java))
        val controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture.addListener({
            controller = controllerFuture.get()
            controller?.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playPauseBtn.text = if (isPlaying) "PAUSE" else "PLAY"
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) playNextTrack()
                }
            })
        }, MoreExecutors.directExecutor())

        // 5-Tap Secret Admin Panel Trigger
        brandHeaderTrigger.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastTapTime < 1200) tapCount++ else tapCount = 1
            lastTapTime = now
            if (tapCount >= 5) {
                tapCount = 0
                openAdminAuthDialog()
            }
        }

        searchBtn.setOnClickListener {
            val q = searchInput.text.toString().trim()
            if (q.isNotEmpty()) searchTracks(q)
        }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                searchBtn.performClick()
                true
            } else false
        }

        songList.setOnItemClickListener { _, _, pos, _ -> playAtIndex(pos) }
        playPauseBtn.setOnClickListener { controller?.let { if (it.isPlaying) it.pause() else it.play() } }
        nextBtn.setOnClickListener { playNextTrack() }
        prevBtn.setOnClickListener { if (currentIndex > 0) playAtIndex(currentIndex - 1) }

        loopBtn.setOnClickListener {
            isLoopOne = !isLoopOne
            controller?.repeatMode = if (isLoopOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            loopBtn.setTextColor(if (isLoopOne) Color.parseColor("#00F0FF") else Color.parseColor("#94A3B8"))
        }

        shuffleBtn.setOnClickListener {
            isShuffle = !isShuffle
            shuffleBtn.setTextColor(if (isShuffle) Color.parseColor("#00F0FF") else Color.parseColor("#94A3B8"))
        }

        likeCurrentBtn.setOnClickListener {
            if (currentIndex in tracks.indices) {
                saveLikedTrack(tracks[currentIndex])
                Toast.makeText(this, "Saved to Liked Songs ♥", Toast.LENGTH_SHORT).show()
            }
        }

        likedTabBtn.setOnClickListener { showLikedTracks() }

        musicSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) controller?.seekTo(progress.toLong())
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        startProgressUpdater()
        loadInitialFeed()
    }

    private fun setupMoodChips() {
        val moods = listOf("🔥 Trending DJ", "🚜 Punjabi Bass", "⚡ Gaming Phonk", "🌙 Lo-Fi Night", "🎬 Hindi Hits")
        val container = findViewById<LinearLayout>(R.id.chipsContainer)
        for (m in moods) {
            val tv = TextView(this).apply {
                text = m
                setTextColor(Color.WHITE)
                textSize = 12f
                setBackgroundResource(R.drawable.bg_pill_cyan)
                setPadding(32, 16, 32, 16)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.marginEnd = 16
                layoutParams = lp
                setOnClickListener { searchTracks(m.substringAfter(" ") + " songs") }
            }
            container.addView(tv)
        }
    }

    private fun getActiveNodes(): List<String> {
        val customNode = prefs.getString("custom_node", "")?.trim() ?: ""
        return if (customNode.startsWith("http")) listOf(customNode) + defaultNodes else defaultNodes
    }

    private fun loadInitialFeed() {
        val pinnedJson = prefs.getString("pinned_tracks", "[]") ?: "[]"
        val arr = JSONArray(pinnedJson)
        if (arr.length() > 0) {
            tracks.clear()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                tracks.add(Track(o.getString("title"), "★ Admin Featured", o.getString("id"), "PINNED"))
            }
            adapter.notifyDataSetChanged()
            statusText.text = "Loaded ${tracks.size} Admin Featured Tracks"
        } else {
            searchTracks("Punjabi Bass Boosted DJ Songs")
        }
    }

        private fun searchTracks(query: String) {
        if (prefs.getBoolean("maintenance_mode", false)) {
            statusText.text = "🔒 App Locked by Admin Maintenance Mode"
            return
        }
        statusText.text = "Searching '$query'..."
        CoroutineScope(Dispatchers.IO).launch {
            val encoded = URLEncoder.encode(query, "UTF-8")
            tracks.clear()

            // 1. Primary Ultra-Fast Music Engine (Direct High-Speed Audio URLs, Zero Node Busy)
            val saavnMirrors = listOf(
                "https://saavn.dev/api/search/songs?query=$encoded&limit=25",
                "https://jiosaavn-api-privatecvc2.vercel.app/search/songs?query=$encoded&limit=25"
            )
            for (apiUrl in saavnMirrors) {
                try {
                    val req = Request.Builder().url(apiUrl).header("User-Agent", "Mozilla/5.0").build()
                    val body = client.newCall(req).execute().body?.string() ?: continue
                    val root = JSONObject(body)
                    val results = root.optJSONObject("data")?.optJSONArray("results") ?: continue
                    for (i in 0 until results.length()) {
                        val item = results.getJSONObject(i)
                        val name = item.optString("name", "").replace("&quot;", "\"").replace("&amp;", "&")
                        val artistsObj = item.optJSONObject("artists")?.optJSONArray("primary")
                        val artistName = if (artistsObj != null && artistsObj.length() > 0)
                            artistsObj.getJSONObject(0).optString("name", "Artist") else "ROG Music"
                        val durSec = item.optInt("duration", 0)
                        val durStr = if (durSec > 0) String.format("%d:%02d", durSec / 60, durSec % 60) else "HQ"
                        val dlUrls = item.optJSONArray("downloadUrl")
                        var streamUrl = ""
                        if (dlUrls != null && dlUrls.length() > 0) {
                            val highQ = prefs.getBoolean("high_bitrate", true)
                            val pick = if (highQ) dlUrls.length() - 1 else minOf(2, dlUrls.length() - 1)
                            streamUrl = dlUrls.getJSONObject(pick).optString("url", "")
                        }
                        if (name.isNotEmpty() && streamUrl.isNotEmpty()) {
                            tracks.add(Track(name, artistName, item.optString("id", ""), durStr, streamUrl))
                        }
                    }
                    if (tracks.isNotEmpty()) break
                } catch (_: Exception) {}
            }

            // 2. Fallback to Updated Piped / Invidious Nodes if needed
            if (tracks.isEmpty()) {
                val liveNodes = getActiveNodes() + listOf("https://pipedapi.nosebs.ru", "https://piped-api.lunar.icu")
                for (host in liveNodes) {
                    try {
                        val req = Request.Builder().url("$host/search?q=$encoded&filter=music_songs").build()
                        val body = client.newCall(req).execute().body?.string() ?: continue
                        val items = JSONObject(body).getJSONArray("items")
                        for (i in 0 until minOf(items.length(), 25)) {
                            val obj = items.getJSONObject(i)
                            val id = obj.optString("url", "").substringAfter("v=").substringBefore("&")
                            if (id.isNotEmpty()) {
                                val durSec = obj.optInt("duration", 0)
                                val durStr = if (durSec > 0) String.format("%d:%02d", durSec / 60, durSec % 60) else "STREAM"
                                tracks.add(Track(obj.optString("title", "Track"), obj.optString("uploaderName", "Artist"), id, durStr))
                            }
                        }
                        if (tracks.isNotEmpty()) break
                    } catch (_: Exception) {}
                }
            }

            withContext(Dispatchers.Main) {
                currentIndex = -1
                adapter.notifyDataSetChanged()
                statusText.text = if (tracks.isNotEmpty())
                    "● ${tracks.size} Ad-Free Tracks Ready • Tap to Play"
                else
                    "Check internet connection & tap GO"
            }
        }
    }

    private fun playAtIndex(index: Int) {
        if (index !in tracks.indices) return
        currentIndex = index
        adapter.notifyDataSetChanged()
        val track = tracks[index]
        nowPlayingText.text = track.title
        nowArtistText.text = "${track.artist} • Loading..."
        statusText.text = "Starting zero-load background stream..."

        val highQuality = prefs.getBoolean("high_bitrate", true)

        // Direct Instant Playback if stream URL is already resolved
        if (track.directUrl.isNotEmpty()) {
            prefs.edit().putInt("total_plays", prefs.getInt("total_plays", 0) + 1).apply()
            val item = MediaItem.Builder()
                .setUri(track.directUrl)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).build())
                .build()
            controller?.setMediaItem(item)
            controller?.prepare()
            controller?.play()
            nowArtistText.text = "${track.artist} • ${if (highQuality) "320kbps HD" else "96kbps Saver"}"
            statusText.text = "▶ Playing in Background (Screen-Off Safe)"
            return
        }

        CoroutineScope(Dispatchers.IO).launch {
            val liveNodes = getActiveNodes() + listOf("https://pipedapi.nosebs.ru", "https://piped-api.lunar.icu")
            for (host in liveNodes) {
                try {
                    val req = Request.Builder().url("$host/streams/${track.videoId}").build()
                    val body = client.newCall(req).execute().body?.string() ?: continue
                    val streams = JSONObject(body).getJSONArray("audioStreams")
                    if (streams.length() > 0) {
                        val idx = if (highQuality && streams.length() > 1) streams.length() - 1 else 0
                        val audioUrl = streams.getJSONObject(idx).getString("url")
                        prefs.edit().putInt("total_plays", prefs.getInt("total_plays", 0) + 1).apply()
                        withContext(Dispatchers.Main) {
                            val item = MediaItem.Builder()
                                .setUri(audioUrl)
                                .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).build())
                                .build()
                            controller?.setMediaItem(item)
                            controller?.prepare()
                            controller?.play()
                            nowArtistText.text = "${track.artist} • ${if (highQuality) "High Bass 128kbps" else "Gaming Saver 64kbps"}"
                            statusText.text = "▶ Background Audio Active (Screen-Off Safe)"
                        }
                        return@launch
                    }
                } catch (_: Exception) {}
            }
            withContext(Dispatchers.Main) { statusText.text = "Stream unavailable — try another track" }
        }
    }

    private fun playNextTrack() {
        if (tracks.isEmpty()) return
        val next = if (isShuffle) (tracks.indices).random() else (currentIndex + 1) % tracks.size
        playAtIndex(next)
    }

    private fun saveLikedTrack(t: Track) {
        val arr = JSONArray(prefs.getString("liked_songs", "[]"))
        val obj = JSONObject().put("title", t.title).put("artist", t.artist).put("id", t.videoId)
        arr.put(obj)
        prefs.edit().putString("liked_songs", arr.toString()).apply()
    }

    private fun showLikedTracks() {
        val arr = JSONArray(prefs.getString("liked_songs", "[]"))
        tracks.clear()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            tracks.add(Track(o.getString("title"), o.getString("artist"), o.getString("id"), "♥ SAVED"))
        }
        currentIndex = -1
        adapter.notifyDataSetChanged()
        statusText.text = "♥ Liked Library (${tracks.size} songs)"
    }

    private fun startProgressUpdater() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                controller?.let {
                    if (it.duration > 0) {
                        musicSeekBar.max = it.duration.toInt()
                        musicSeekBar.progress = it.currentPosition.toInt()
                        timeCurrent.text = formatMs(it.currentPosition)
                        timeTotal.text = formatMs(it.duration)
                    }
                }
                handler.postDelayed(this, 1000)
            }
        }, 1000)
    }

    private fun formatMs(ms: Long): String {
        val sec = (ms / 1000).toInt()
        return String.format("%d:%02d", sec / 60, sec % 60)
    }

    // ==================== ADVANCED ADMIN PANEL ====================
    private fun openAdminAuthDialog() {
        val savedPass = prefs.getString("admin_pass", null)
        val input = EditText(this).apply {
            hint = if (savedPass == null) "Set Your Secret Admin Password" else "Enter Admin Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle(if (savedPass == null) "🔐 Setup ROG Admin Password" else "🔐 ROG Admin Control Access")
            .setView(input)
            .setPositiveButton("UNLOCK") { _, _ ->
                val entered = input.text.toString().trim()
                if (entered.isEmpty()) return@setPositiveButton
                if (savedPass == null) {
                    prefs.edit().putString("admin_pass", entered).apply()
                    Toast.makeText(this, "Admin Password Saved!", Toast.LENGTH_SHORT).show()
                    showAdvancedAdminDashboard()
                } else if (entered == savedPass) {
                    showAdvancedAdminDashboard()
                } else {
                    Toast.makeText(this, "❌ Wrong Admin Password!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun showAdvancedAdminDashboard() {
        val plays = prefs.getInt("total_plays", 0)
        val options = arrayOf(
            "📊 Analytics: Total Streams Played ($plays)",
            "🌐 Set Custom Stream API Node URL",
            "📌 Pin Featured Song (YouTube Video ID)",
            "📢 Edit Top App Announcement Banner",
            "🎚️ Audio Quality: ${if (prefs.getBoolean("high_bitrate", true)) "High Bass (128kbps)" else "Gaming Data Saver (64kbps)"}",
            "🔒 Maintenance Lock: ${if (prefs.getBoolean("maintenance_mode", false)) "ON (Locked)" else "OFF (Public)"}",
            "🔑 Change Admin Password",
            "🧹 Clear Pinned Songs & Cache"
        )
        AlertDialog.Builder(this)
            .setTitle("⚡ ROG MUSIC — ADMIN PANEL")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> Toast.makeText(this, "Total Ad-Free Streams: $plays", Toast.LENGTH_LONG).show()
                    1 -> promptAdminInput("Custom Piped/Invidious API URL", "custom_node", "https://pipedapi.kavin.rocks")
                    2 -> promptPinTrack()
                    3 -> promptAdminInput("Top Banner Notice Text", "banner_text", "AD-FREE • ZERO-LOAD GAMING AUDIO") { applyAdminSettings() }
                    4 -> {
                        val cur = prefs.getBoolean("high_bitrate", true)
                        prefs.edit().putBoolean("high_bitrate", !cur).apply()
                        Toast.makeText(this, "Bitrate Mode Switched!", Toast.LENGTH_SHORT).show()
                    }
                    5 -> {
                        val cur = prefs.getBoolean("maintenance_mode", false)
                        prefs.edit().putBoolean("maintenance_mode", !cur).apply()
                        Toast.makeText(this, "Maintenance Mode: ${!cur}", Toast.LENGTH_SHORT).show()
                    }
                    6 -> promptAdminInput("New Admin Password", "admin_pass", "")
                    7 -> {
                        prefs.edit().remove("pinned_tracks").apply()
                        cacheDir.deleteRecursively()
                        Toast.makeText(this, "Pinned Tracks & Cache Cleared!", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("CLOSE", null)
            .show()
    }

    private fun promptAdminInput(title: String, key: String, hintText: String, onDone: (() -> Unit)? = null) {
        val et = EditText(this).apply {
            hint = hintText
            setText(prefs.getString(key, ""))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(et)
            .setPositiveButton("SAVE") { _, _ ->
                prefs.edit().putString(key, et.text.toString().trim()).apply()
                onDone?.invoke()
                Toast.makeText(this, "✅ Updated!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun promptPinTrack() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
        val titleEt = EditText(this).apply { hint = "Song Display Title (e.g. 295 - Sidhu)" }
        val idEt = EditText(this).apply { hint = "YouTube Video ID (11 chars, e.g. n_FCrCQ6-bA)" }
        layout.addView(titleEt); layout.addView(idEt)

        AlertDialog.Builder(this)
            .setTitle("📌 Pin Song to Home Feed")
            .setView(layout)
            .setPositiveButton("PIN SONG") { _, _ ->
                val t = titleEt.text.toString().trim()
                val id = idEt.text.toString().trim()
                if (t.isNotEmpty() && id.isNotEmpty()) {
                    val arr = JSONArray(prefs.getString("pinned_tracks", "[]"))
                    arr.put(JSONObject().put("title", t).put("id", id))
                    prefs.edit().putString("pinned_tracks", arr.toString()).apply()
                    loadInitialFeed()
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun applyAdminSettings() {
        val banner = prefs.getString("banner_text", "")
        if (!banner.isNullOrEmpty()) announcementBanner.text = banner
    }
}

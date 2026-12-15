package com.roghub.music

import android.annotation.SuppressLint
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
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class Track(
    val title: String,
    val artist: String,
    val videoId: String,
    val duration: String = "FULL",
    val directUrl: String = ""
)

class MainActivity : AppCompatActivity() {
    private var controller: MediaController? = null
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val tracks = mutableListOf<Track>()
    private var currentIndex = -1
    private var currentMode = "MUSIC" // MUSIC, VIDEOS, MOVIES
    private var isDarkMode = true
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
    private lateinit var videoPlayerContainer: FrameLayout
    private lateinit var videoWebView: WebView

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("rog_music_admin", Context.MODE_PRIVATE) }

    private val pipedInvidiousMirrors = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://pipedapi.nosebs.ru",
        "https://piped-api.lunar.icu",
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de"
    )

    @SuppressLint("SetJavaScriptEnabled")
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
        val watchCurrentBtn = findViewById<Button>(R.id.watchCurrentBtn)
        val closeVideoBtn = findViewById<Button>(R.id.closeVideoBtn)
        val likedTabBtn = findViewById<TextView>(R.id.likedTabBtn)
        val themeToggleBtn = findViewById<Button>(R.id.themeToggleBtn)
        val brandHeaderTrigger = findViewById<LinearLayout>(R.id.brandHeaderTrigger)
        val tabMusicBtn = findViewById<Button>(R.id.tabMusicBtn)
        val tabVideoBtn = findViewById<Button>(R.id.tabVideoBtn)
        val tabMoviesBtn = findViewById<Button>(R.id.tabMoviesBtn)

        statusText = findViewById(R.id.statusText)
        nowPlayingText = findViewById(R.id.nowPlayingText)
        nowArtistText = findViewById(R.id.nowArtistText)
        playPauseBtn = findViewById(R.id.playPauseBtn)
        musicSeekBar = findViewById(R.id.musicSeekBar)
        timeCurrent = findViewById(R.id.timeCurrent)
        timeTotal = findViewById(R.id.timeTotal)
        announcementBanner = findViewById(R.id.announcementBanner)
        videoPlayerContainer = findViewById(R.id.videoPlayerContainer)
        videoWebView = findViewById(R.id.videoWebView)

        // Setup Inline HD Video & Movie WebView
        videoWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        videoWebView.webChromeClient = WebChromeClient()
        videoWebView.webViewClient = WebViewClient()

        isDarkMode = prefs.getBoolean("dark_mode", true)
        applyTheme()
        applyAdminSettings()
        setupMoodChips()

        adapter = object : ArrayAdapter<Track>(this, android.R.layout.simple_list_item_2, android.R.id.text1, tracks) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent)
                view.setBackgroundColor(if (isDarkMode) Color.parseColor("#111827") else Color.parseColor("#FFFFFF"))
                view.setPadding(28, 22, 28, 22)
                val t1 = view.findViewById<TextView>(android.R.id.text1)
                val t2 = view.findViewById<TextView>(android.R.id.text2)
                val item = tracks[position]
                val icon = when (currentMode) {
                    "MOVIES" -> "🍿"
                    "VIDEOS" -> "🎬"
                    else -> if (position == currentIndex) "🔊" else "🎵"
                }
                t1.text = "$icon ${item.title}"
                t1.setTextColor(
                    if (position == currentIndex) Color.parseColor("#FF1E56")
                    else if (isDarkMode) Color.WHITE else Color.parseColor("#0F172A")
                )
                t1.textSize = 14f
                t2.text = "${item.artist}  •  ${item.duration}"
                t2.setTextColor(if (isDarkMode) Color.parseColor("#94A3B8") else Color.parseColor("#475569"))
                t2.textSize = 12f
                return view
            }
        }
        songList.adapter = adapter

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

        // Dark / Light Mode Toggle
        themeToggleBtn.setOnClickListener {
            isDarkMode = !isDarkMode
            prefs.edit().putBoolean("dark_mode", isDarkMode).apply()
            themeToggleBtn.text = if (isDarkMode) "☀️" else "🌙"
            applyTheme()
            adapter.notifyDataSetChanged()
        }

        // Mode Tabs: MUSIC | VIDEOS | MOVIES
        fun selectTab(mode: String) {
            currentMode = mode
            tabMusicBtn.setBackgroundColor(Color.parseColor(if (mode == "MUSIC") "#00F0FF" else "#1E293B"))
            tabMusicBtn.setTextColor(Color.parseColor(if (mode == "MUSIC") "#050814" else "#FFFFFF"))
            tabVideoBtn.setBackgroundColor(Color.parseColor(if (mode == "VIDEOS") "#00F0FF" else "#1E293B"))
            tabVideoBtn.setTextColor(Color.parseColor(if (mode == "VIDEOS") "#050814" else "#FFFFFF"))
            tabMoviesBtn.setBackgroundColor(Color.parseColor(if (mode == "MOVIES") "#00F0FF" else "#1E293B"))
            tabMoviesBtn.setTextColor(Color.parseColor(if (mode == "MOVIES") "#050814" else "#FFFFFF"))

            when (mode) {
                "MUSIC" -> {
                    videoPlayerContainer.visibility = View.GONE
                    searchTracks("Trending Punjabi & English Hit Songs")
                }
                "VIDEOS" -> searchTracks("4K Official Music Video 2026")
                "MOVIES" -> searchTracks("Full Hindi Bollywood & South Dubbed Movie HD")
            }
        }
        tabMusicBtn.setOnClickListener { selectTab("MUSIC") }
        tabVideoBtn.setOnClickListener { selectTab("VIDEOS") }
        tabMoviesBtn.setOnClickListener { selectTab("MOVIES") }

        // 5-Tap Admin Trigger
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
            if (q.isNotEmpty()) {
                val finalQ = if (currentMode == "MOVIES" && !q.lowercase().contains("movie")) "$q full movie hindi" else q
                searchTracks(finalQ)
            }
        }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                searchBtn.performClick()
                true
            } else false
        }

        songList.setOnItemClickListener { _, _, pos, _ ->
            if (currentMode == "VIDEOS" || currentMode == "MOVIES") {
                watchTrackVideo(tracks[pos])
            } else {
                playAtIndex(pos, appendRelated = true)
            }
        }

        watchCurrentBtn.setOnClickListener {
            if (currentIndex in tracks.indices) {
                watchTrackVideo(tracks[currentIndex])
            } else {
                Toast.makeText(this, "Play or select any song first!", Toast.LENGTH_SHORT).show()
            }
        }

        closeVideoBtn.setOnClickListener {
            videoWebView.loadUrl("about:blank")
            videoPlayerContainer.visibility = View.GONE
            if (currentIndex in tracks.indices) playAtIndex(currentIndex, appendRelated = false)
        }

        playPauseBtn.setOnClickListener { controller?.let { if (it.isPlaying) it.pause() else it.play() } }
        nextBtn.setOnClickListener { playNextTrack() }
        prevBtn.setOnClickListener { if (currentIndex > 0) playAtIndex(currentIndex - 1, appendRelated = false) }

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
                Toast.makeText(this, "Saved to Library ♥", Toast.LENGTH_SHORT).show()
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
        searchTracks("Justin Bieber & Punjabi Top Hits")
    }

    private fun applyTheme() {
        val root = findViewById<LinearLayout>(R.id.rootContainer)
        val topBar = findViewById<LinearLayout>(R.id.topHeaderBar)
        val bottomBar = findViewById<LinearLayout>(R.id.bottomPlayerBar)
        val searchBox = findViewById<EditText>(R.id.searchInput)

        if (isDarkMode) {
            root.setBackgroundColor(Color.parseColor("#070A12"))
            topBar.setBackgroundColor(Color.parseColor("#0B101D"))
            bottomBar.setBackgroundColor(Color.parseColor("#0F172A"))
            searchBox.setBackgroundColor(Color.parseColor("#111827"))
            searchBox.setTextColor(Color.WHITE)
            nowPlayingText.setTextColor(Color.WHITE)
        } else {
            root.setBackgroundColor(Color.parseColor("#F1F5F9"))
            topBar.setBackgroundColor(Color.parseColor("#FFFFFF"))
            bottomBar.setBackgroundColor(Color.parseColor("#E2E8F0"))
            searchBox.setBackgroundColor(Color.parseColor("#FFFFFF"))
            searchBox.setTextColor(Color.parseColor("#0F172A"))
            nowPlayingText.setTextColor(Color.parseColor("#0F172A"))
        }
    }

    private fun setupMoodChips() {
        val moods = listOf(
            "🌍 Justin Bieber",
            "🚜 Punjabi Bass",
            "⚡ Gaming Phonk",
            "🎬 Bollywood Hits",
            "🍿 Full Hindi Movies",
            "🌙 Lo-Fi Night"
        )
        val container = findViewById<LinearLayout>(R.id.chipsContainer)
        for (m in moods) {
            val tv = TextView(this).apply {
                text = m
                setTextColor(Color.WHITE)
                textSize = 11f
                setBackgroundResource(R.drawable.bg_pill_cyan)
                setPadding(28, 14, 28, 14)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.marginEnd = 14
                layoutParams = lp
                setOnClickListener {
                    val q = m.substringAfter(" ")
                    if (q.contains("Movie")) {
                        currentMode = "MOVIES"
                        searchTracks("Full Hindi Dubbed Action Movie 2025 2026")
                    } else {
                        searchTracks("$q full song")
                    }
                }
            }
            container.addView(tv)
        }
    }

    // ==================== FULL-LENGTH MULTI-ENGINE SEARCH ====================
    private fun searchTracks(query: String, appendMode: Boolean = false) {
        if (prefs.getBoolean("maintenance_mode", false)) {
            statusText.text = "🔒 Locked by Admin Maintenance Mode"
            return
        }
        if (!appendMode) statusText.text = "Searching '$query'..."

        CoroutineScope(Dispatchers.IO).launch {
            val fetched = mutableListOf<Track>()
            val encoded = URLEncoder.encode(query, "UTF-8")

            // Engine 1: YouTube Innertube Web Search (Gets EVERY global artist: Justin Bieber, Punjabi, Movies, Full Length)
            try {
                val ytPayload = """
                {
                  "context": { "client": { "clientName": "WEB", "clientVersion": "2.20241120.01.00", "hl": "en", "gl": "IN" } },
                  "query": ${JSONObject.quote(query)}
                }
                """.trimIndent()
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
                    .post(ytPayload.toRequestBody("application/json".toMediaType()))
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .build()
                val body = client.newCall(req).execute().body?.string() ?: ""
                parseInnertubeResults(body, fetched)
            } catch (_: Exception) {}

            // Engine 2: Piped / Invidious Mirrors Backup
            if (fetched.isEmpty()) {
                val customNode = prefs.getString("custom_node", "")?.trim() ?: ""
                val nodes = if (customNode.startsWith("http")) listOf(customNode) + pipedInvidiousMirrors else pipedInvidiousMirrors
                for (host in nodes) {
                    try {
                        val url = if (host.contains("inv")) "$host/api/v1/search?q=$encoded" else "$host/search?q=$encoded&filter=all"
                        val req = Request.Builder().url(url).build()
                        val body = client.newCall(req).execute().body?.string() ?: continue
                        if (body.trim().startsWith("[")) {
                            val arr = JSONArray(body)
                            for (i in 0 until minOf(arr.length(), 25)) {
                                val o = arr.getJSONObject(i)
                                val vid = o.optString("videoId", "")
                                val dur = o.optInt("lengthSeconds", 0)
                                if (vid.isNotEmpty()) {
                                    fetched.add(Track(o.optString("title", "Track"), o.optString("author", "YouTube"), vid, formatSec(dur)))
                                }
                            }
                        } else {
                            val items = JSONObject(body).optJSONArray("items") ?: continue
                            for (i in 0 until minOf(items.length(), 25)) {
                                val o = items.getJSONObject(i)
                                val vid = o.optString("url", "").substringAfter("v=").substringBefore("&")
                                val dur = o.optInt("duration", 0)
                                if (vid.isNotEmpty()) {
                                    fetched.add(Track(o.optString("title", "Track"), o.optString("uploaderName", "Artist"), vid, formatSec(dur)))
                                }
                            }
                        }
                        if (fetched.isNotEmpty()) break
                    } catch (_: Exception) {}
                }
            }

            withContext(Dispatchers.Main) {
                if (fetched.isNotEmpty()) {
                    if (appendMode) {
                        val existingIds = tracks.map { it.videoId }.toSet()
                        val newRelated = fetched.filter { it.videoId !in existingIds }.take(12)
                        tracks.addAll(newRelated)
                        adapter.notifyDataSetChanged()
                        statusText.text = "▶ Playing Full Track • +${newRelated.size} Related Songs Queued"
                    } else {
                        tracks.clear()
                        tracks.addAll(fetched)
                        currentIndex = -1
                        adapter.notifyDataSetChanged()
                        statusText.text = "● ${tracks.size} Full-Length Results Ready"
                    }
                } else if (!appendMode) {
                    statusText.text = "No results — check network & tap GO"
                }
            }
        }
    }

    private fun parseInnertubeResults(jsonStr: String, out: MutableList<Track>) {
        // Fast regex extractor for videoRenderer blocks from YouTube Innertube response
        val regex = Regex("\"videoRenderer\":\\{\"videoId\":\"([a-zA-Z0-9_-]{11})\".*?\"title\":\\{\"runs\":\\[\\{\"text\":\"(.*?)\"\\}\\].*?\"longBylineText\":\\{\"runs\":\\[\\{\"text\":\"(.*?)\"\\}.*?\"lengthText\":\\{.*?\"simpleText\":\"([0-9:]+)\"")
        for (m in regex.findAll(jsonStr)) {
            val id = m.groupValues[1]
            val title = m.groupValues[2].replace("\\u0026", "&").replace("\\\"", "\"")
            val artist = m.groupValues[3].replace("\\u0026", "&")
            val dur = m.groupValues[4]
            if (out.none { it.videoId == id }) {
                out.add(Track(title, artist, id, dur))
            }
            if (out.size >= 30) break
        }
    }

    // ==================== FULL-LENGTH BACKGROUND AUDIO ENGINE ====================
    private fun playAtIndex(index: Int, appendRelated: Boolean) {
        if (index !in tracks.indices) return
        currentIndex = index
        adapter.notifyDataSetChanged()
        val track = tracks[index]
        nowPlayingText.text = track.title
        nowArtistText.text = "${track.artist} • Fetching Full Stream (${track.duration})..."
        statusText.text = "Loading full-length background audio..."

        // Auto-fetch related songs when user plays a searched track
        if (appendRelated) {
            searchTracks("${track.artist} ${track.title.take(20)} mix", appendMode = true)
        }

        val highQuality = prefs.getBoolean("high_bitrate", true)

        CoroutineScope(Dispatchers.IO).launch {
            var fullAudioUrl = resolveFullYouTubeAudio(track.videoId, highQuality)

            // Backup via Piped/Invidious audio streams
            if (fullAudioUrl.isEmpty()) {
                for (host in pipedInvidiousMirrors) {
                    try {
                        val url = if (host.contains("inv")) "$host/api/v1/videos/${track.videoId}" else "$host/streams/${track.videoId}"
                        val req = Request.Builder().url(url).build()
                        val body = client.newCall(req).execute().body?.string() ?: continue
                        val root = JSONObject(body)
                        val streams = root.optJSONArray("audioStreams") ?: root.optJSONArray("adaptiveFormats") ?: continue
                        for (i in 0 until streams.length()) {
                            val s = streams.getJSONObject(i)
                            val mime = s.optString("mimeType", s.optString("type", ""))
                            val u = s.optString("url", "")
                            if (u.isNotEmpty() && (mime.contains("audio") || s.has("bitrate"))) {
                                fullAudioUrl = u
                                if (highQuality) break
                            }
                        }
                        if (fullAudioUrl.isNotEmpty()) break
                    } catch (_: Exception) {}
                }
            }

            withContext(Dispatchers.Main) {
                if (fullAudioUrl.isNotEmpty()) {
                    prefs.edit().putInt("total_plays", prefs.getInt("total_plays", 0) + 1).apply()
                    val item = MediaItem.Builder()
                        .setUri(fullAudioUrl)
                        .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).build())
                        .build()
                    controller?.setMediaItem(item)
                    controller?.prepare()
                    controller?.play()
                    nowArtistText.text = "${track.artist} • FULL (${track.duration})"
                    statusText.text = "▶ Full Song Playing in Background"
                } else {
                    // Seamless fallback: Play inside embedded player so user NEVER gets stuck
                    statusText.text = "Switching to HD Stream Player..."
                    watchTrackVideo(track)
                }
            }
        }
    }

    private fun resolveFullYouTubeAudio(videoId: String, highQuality: Boolean): String {
        try {
            val payload = """
            {
              "context": {
                "client": {
                  "clientName": "ANDROID_MUSIC",
                  "clientVersion": "6.42.52",
                  "androidSdkVersion": 34,
                  "hl": "en",
                  "gl": "IN"
                }
              },
              "videoId": "$videoId"
            }
            """.trimIndent()
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/player?prettyPrint=false")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .header("User-Agent", "com.google.android.apps.youtube.music/6.42.52 (Linux; U; Android 14)")
                .build()
            val body = client.newCall(req).execute().body?.string() ?: return ""
            val formats = JSONObject(body).optJSONObject("streamingData")?.optJSONArray("adaptiveFormats") ?: return ""
            var bestUrl = ""
            for (i in 0 until formats.length()) {
                val f = formats.getJSONObject(i)
                val mime = f.optString("mimeType", "")
                val u = f.optString("url", "")
                if (mime.startsWith("audio/") && u.isNotEmpty()) {
                    bestUrl = u
                    if (!highQuality) break
                }
            }
            return bestUrl
        } catch (_: Exception) {
            return ""
        }
    }

    // ==================== WATCH VIDEO & MOVIES INLINE PLAYER ====================
    private fun watchTrackVideo(track: Track) {
        controller?.pause()
        currentIndex = tracks.indexOf(track)
        adapter.notifyDataSetChanged()
        nowPlayingText.text = track.title
        nowArtistText.text = "${track.artist} • HD Video / Movie Mode"
        videoPlayerContainer.visibility = View.VISIBLE

        val html = """
        <!DOCTYPE html>
        <html>
        <body style="margin:0;background:#000;overflow:hidden;">
          <iframe width="100%" height="100%"
            src="https://www.youtube-nocookie.com/embed/${track.videoId}?autoplay=1&rel=0&modestbranding=1"
            frameborder="0" allow="autoplay; encrypted-media; fullscreen" allowfullscreen>
          </iframe>
        </body>
        </html>
        """.trimIndent()
        videoWebView.loadDataWithBaseURL("https://www.youtube-nocookie.com", html, "text/html", "UTF-8", null)
        statusText.text = "🎬 Watching HD Video / Movie • Tap MINIMIZE TO BG for Audio"
    }

    private fun playNextTrack() {
        if (tracks.isEmpty()) return
        val next = if (isShuffle) tracks.indices.random() else (currentIndex + 1) % tracks.size
        playAtIndex(next, appendRelated = false)
    }

    private fun saveLikedTrack(t: Track) {
        val arr = JSONArray(prefs.getString("liked_songs", "[]"))
        arr.put(JSONObject().put("title", t.title).put("artist", t.artist).put("id", t.videoId).put("dur", t.duration))
        prefs.edit().putString("liked_songs", arr.toString()).apply()
    }

    private fun showLikedTracks() {
        val arr = JSONArray(prefs.getString("liked_songs", "[]"))
        tracks.clear()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            tracks.add(Track(o.getString("title"), o.getString("artist"), o.getString("id"), o.optString("dur", "♥")))
        }
        currentIndex = -1
        adapter.notifyDataSetChanged()
        statusText.text = "♥ Saved Library (${tracks.size} items)"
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

    private fun formatMs(ms: Long): String = formatSec((ms / 1000).toInt())
    private fun formatSec(sec: Int): String = if (sec > 0) String.format("%d:%02d", sec / 60, sec % 60) else "FULL"

    // ==================== SECRET ADMIN PANEL ====================
    private fun openAdminAuthDialog() {
        val savedPass = prefs.getString("admin_pass", null)
        val input = EditText(this).apply {
            hint = if (savedPass == null) "Create Secret Admin Password" else "Enter Admin Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle(if (savedPass == null) "🔐 Setup Admin Password" else "🔐 ROG Admin Control")
            .setView(input)
            .setPositiveButton("UNLOCK") { _, _ ->
                val entered = input.text.toString().trim()
                if (entered.isEmpty()) return@setPositiveButton
                if (savedPass == null) {
                    prefs.edit().putString("admin_pass", entered).apply()
                    showAdvancedAdminDashboard()
                } else if (entered == savedPass) {
                    showAdvancedAdminDashboard()
                } else {
                    Toast.makeText(this, "❌ Wrong Password!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun showAdvancedAdminDashboard() {
        val plays = prefs.getInt("total_plays", 0)
        val options = arrayOf(
            "📊 Analytics: Total Full Streams ($plays)",
            "🌐 Set Custom Stream Node URL",
            "📢 Edit Top Scrolling Notice",
            "🎚️ Audio Mode: ${if (prefs.getBoolean("high_bitrate", true)) "HD Bass" else "Gaming Saver"}",
            "🔒 Maintenance Lock: ${if (prefs.getBoolean("maintenance_mode", false)) "ON" else "OFF"}",
            "🔑 Change Admin Password"
        )
        AlertDialog.Builder(this)
            .setTitle("⚡ ROG STREAM — ADMIN PANEL")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> Toast.makeText(this, "Total Full Streams: $plays", Toast.LENGTH_LONG).show()
                    1 -> promptAdminInput("Custom Piped/Invidious URL", "custom_node", "https://pipedapi.kavin.rocks")
                    2 -> promptAdminInput("Top Banner Notice", "banner_text", "FULL SONGS • HD VIDEOS • MOVIES") { applyAdminSettings() }
                    3 -> {
                        val cur = prefs.getBoolean("high_bitrate", true)
                        prefs.edit().putBoolean("high_bitrate", !cur).apply()
                        Toast.makeText(this, "Audio Quality Updated!", Toast.LENGTH_SHORT).show()
                    }
                    4 -> {
                        val cur = prefs.getBoolean("maintenance_mode", false)
                        prefs.edit().putBoolean("maintenance_mode", !cur).apply()
                        Toast.makeText(this, "Maintenance Mode: ${!cur}", Toast.LENGTH_SHORT).show()
                    }
                    5 -> promptAdminInput("New Admin Password", "admin_pass", "")
                }
            }
            .setNegativeButton("CLOSE", null)
            .show()
    }

    private fun promptAdminInput(title: String, key: String, hintText: String, onDone: (() -> Unit)? = null) {
        val et = EditText(this).apply { hint = hintText; setText(prefs.getString(key, "")) }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(et)
            .setPositiveButton("SAVE") { _, _ ->
                prefs.edit().putString(key, et.text.toString().trim()).apply()
                onDone?.invoke()
                Toast.makeText(this, "✅ Saved!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun applyAdminSettings() {
        val banner = prefs.getString("banner_text", "")
        if (!banner.isNullOrEmpty()) announcementBanner.text = banner
    }
}

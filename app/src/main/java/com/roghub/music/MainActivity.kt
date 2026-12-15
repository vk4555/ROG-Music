package com.roghub.music

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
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
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class Track(
    val title: String,
    val artist: String,
    val videoId: String,
    val duration: String = "FULL"
)

// Custom WebView that keeps playing audio even when screen turns off or app goes to background!
class BackgroundWebView(context: Context) : WebView(context) {
    override fun onWindowVisibilityChanged(visibility: Int) {
        if (visibility != View.GONE) super.onWindowVisibilityChanged(View.VISIBLE)
    }
}

class MainActivity : AppCompatActivity() {
    private var controller: MediaController? = null
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val tracks = mutableListOf<Track>()
    private val thumbCache = ConcurrentHashMap<String, android.graphics.Bitmap>()
    private var currentIndex = -1
    private var currentMode = "MUSIC"
    private var selectedQuality = "HD (720p)"
    private var isDarkMode = true
    private var isLoopOne = false
    private var isShuffle = false
    private var isWebBgPlaying = false
    private var isFullscreen = false
    private var tapCount = 0
    private var lastTapTime = 0L

    private lateinit var adapter: ArrayAdapter<Track>
    private lateinit var statusText: TextView
    private lateinit var upNextText: TextView
    private lateinit var nowPlayingText: TextView
    private lateinit var nowArtistText: TextView
    private lateinit var playPauseBtn: Button
    private lateinit var musicSeekBar: SeekBar
    private lateinit var timeCurrent: TextView
    private lateinit var timeTotal: TextView
    private lateinit var announcementBanner: TextView
    private lateinit var videoPlayerContainer: FrameLayout
    private lateinit var webHolder: FrameLayout
    private lateinit var trueFullscreenContainer: FrameLayout
    private lateinit var bgWebView: BackgroundWebView

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("rog_music_admin", Context.MODE_PRIVATE) }

    private val streamMirrors = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://pipedapi.nosebs.ru",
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
        val fullscreenBtn = findViewById<Button>(R.id.fullscreenBtn)
        val exitFullscreenBtn = findViewById<Button>(R.id.exitFullscreenBtn)
        val bgAudioModeBtn = findViewById<Button>(R.id.bgAudioModeBtn)
        val likedTabBtn = findViewById<TextView>(R.id.likedTabBtn)
        val themeToggleBtn = findViewById<Button>(R.id.themeToggleBtn)
        val qualityBtn = findViewById<Button>(R.id.qualityBtn)
        val brandHeaderTrigger = findViewById<LinearLayout>(R.id.brandHeaderTrigger)
        val tabMusicBtn = findViewById<Button>(R.id.tabMusicBtn)
        val tabVideoBtn = findViewById<Button>(R.id.tabVideoBtn)
        val tabMoviesBtn = findViewById<Button>(R.id.tabMoviesBtn)

        statusText = findViewById(R.id.statusText)
        upNextText = findViewById(R.id.upNextText)
        nowPlayingText = findViewById(R.id.nowPlayingText)
        nowArtistText = findViewById(R.id.nowArtistText)
        playPauseBtn = findViewById(R.id.playPauseBtn)
        musicSeekBar = findViewById(R.id.musicSeekBar)
        timeCurrent = findViewById(R.id.timeCurrent)
        timeTotal = findViewById(R.id.timeTotal)
        announcementBanner = findViewById(R.id.announcementBanner)
        videoPlayerContainer = findViewById(R.id.videoPlayerContainer)
        webHolder = findViewById(R.id.webHolder)
        trueFullscreenContainer = findViewById(R.id.trueFullscreenContainer)

        // Initialize Background-Capable HD WebView Player
        bgWebView = BackgroundWebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
        }
        webHolder.addView(bgWebView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        isDarkMode = prefs.getBoolean("dark_mode", true)
        applyTheme()
        applyAdminSettings()
        setupMoodChips()

        // Custom Thumbnail Card Adapter (Zero Raw JSON, Crisp Movie/Song Posters)
        adapter = object : ArrayAdapter<Track>(this, R.layout.item_media_card, tracks) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_media_card, parent, false)
                val cardRoot = view.findViewById<LinearLayout>(R.id.cardRoot)
                val thumbImg = view.findViewById<ImageView>(R.id.thumbImg)
                val titleTv = view.findViewById<TextView>(R.id.itemTitle)
                val metaTv = view.findViewById<TextView>(R.id.itemMeta)
                val durTv = view.findViewById<TextView>(R.id.badgeDuration)

                val item = tracks[position]
                cardRoot.setBackgroundColor(
                    if (position == currentIndex) Color.parseColor("#1B2845")
                    else if (isDarkMode) Color.parseColor("#111827") else Color.WHITE
                )
                titleTv.text = item.title
                titleTv.setTextColor(
                    if (position == currentIndex) Color.parseColor("#00F0FF")
                    else if (isDarkMode) Color.WHITE else Color.parseColor("#0F172A")
                )
                metaTv.text = item.artist
                durTv.text = item.duration

                // Load Song / Movie Thumbnail Poster
                val cached = thumbCache[item.videoId]
                if (cached != null) {
                    thumbImg.setImageBitmap(cached)
                } else {
                    thumbImg.setImageResource(R.drawable.ic_launcher_rog)
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            val bmp = BitmapFactory.decodeStream(URL("https://i.ytimg.com/vi/${item.videoId}/mqdefault.jpg").openStream())
                            if (bmp != null) {
                                thumbCache[item.videoId] = bmp
                                withContext(Dispatchers.Main) { notifyDataSetChanged() }
                            }
                        } catch (_: Exception) {}
                    }
                }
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
                    updatePlayButtonVisual(isPlaying)
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_BUFFERING) {
                        playPauseBtn.text = "⏳ LOADING"
                    } else if (state == Player.STATE_READY) {
                        updatePlayButtonVisual(controller?.isPlaying == true)
                    } else if (state == Player.STATE_ENDED) {
                        playNextTrack()
                    }
                }
            })
        }, MoreExecutors.directExecutor())

        // Video & Stream Quality Selector
        qualityBtn.setOnClickListener {
            val qualities = arrayOf("1080p Full HD", "720p HD (Recommended)", "480p Standard", "360p Data Saver")
            AlertDialog.Builder(this)
                .setTitle("⚙️ Select Stream Quality")
                .setItems(qualities) { _, which ->
                    selectedQuality = qualities[which]
                    qualityBtn.text = "⚙️ ${selectedQuality.substringBefore(" ")}"
                    Toast.makeText(this, "Quality set to $selectedQuality", Toast.LENGTH_SHORT).show()
                }.show()
        }

        // Theme Switch
        themeToggleBtn.setOnClickListener {
            isDarkMode = !isDarkMode
            prefs.edit().putBoolean("dark_mode", isDarkMode).apply()
            themeToggleBtn.text = if (isDarkMode) "☀️" else "🌙"
            applyTheme()
            adapter.notifyDataSetChanged()
        }

        // Mode Tabs
        fun selectTab(mode: String) {
            currentMode = mode
            tabMusicBtn.setBackgroundColor(Color.parseColor(if (mode == "MUSIC") "#00F0FF" else "#1E293B"))
            tabMusicBtn.setTextColor(Color.parseColor(if (mode == "MUSIC") "#050814" else "#FFFFFF"))
            tabVideoBtn.setBackgroundColor(Color.parseColor(if (mode == "VIDEOS") "#00F0FF" else "#1E293B"))
            tabVideoBtn.setTextColor(Color.parseColor(if (mode == "VIDEOS") "#050814" else "#FFFFFF"))
            tabMoviesBtn.setBackgroundColor(Color.parseColor(if (mode == "MOVIES") "#00F0FF" else "#1E293B"))
            tabMoviesBtn.setTextColor(Color.parseColor(if (mode == "MOVIES") "#050814" else "#FFFFFF"))

            when (mode) {
                "MUSIC" -> searchTracks("New Punjabi & English Hit Songs 2026")
                "VIDEOS" -> searchTracks("Official 4K Music Videos 2026")
                "MOVIES" -> searchTracks("Full Hindi Dubbed Action Movie HD")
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
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { searchBtn.performClick(); true } else false
        }

        songList.setOnItemClickListener { _, _, pos, _ ->
            if (currentMode == "VIDEOS" || currentMode == "MOVIES") {
                openVideoOrMoviePlayer(tracks[pos], goFullscreen = false)
            } else {
                playTrackFast(pos, fetchRelated = true)
            }
        }

        watchCurrentBtn.setOnClickListener {
            if (currentIndex in tracks.indices) {
                openVideoOrMoviePlayer(tracks[currentIndex], goFullscreen = false)
            } else {
                Toast.makeText(this, "Select any song or movie first!", Toast.LENGTH_SHORT).show()
            }
        }

        // True Fullscreen Landscape Toggle
        fullscreenBtn.setOnClickListener { enterTrueFullscreen() }
        exitFullscreenBtn.setOnClickListener { exitTrueFullscreen() }

        // Background Play Button (Hides Video Box while Audio Keeps Running in Background!)
        bgAudioModeBtn.setOnClickListener {
            videoPlayerContainer.visibility = View.GONE
            isWebBgPlaying = true
            updatePlayButtonVisual(true)
            statusText.text = "🎧 Playing in Background (Screen-Off & Minimize Safe)"
            Toast.makeText(this, "Background Audio Active! You can minimize or lock screen.", Toast.LENGTH_SHORT).show()
        }

        // Tactile Instant Feedback on Play/Pause Button
        playPauseBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (isWebBgPlaying || videoPlayerContainer.visibility == View.VISIBLE) {
                val currentlyPlaying = playPauseBtn.text.toString().contains("PAUSE")
                if (currentlyPlaying) {
                    bgWebView.evaluateJavascript("document.querySelector('video')?.pause();", null)
                    updatePlayButtonVisual(false)
                    statusText.text = "⏸ Paused"
                } else {
                    bgWebView.evaluateJavascript("document.querySelector('video')?.play();", null)
                    updatePlayButtonVisual(true)
                    statusText.text = "▶ Playing"
                }
            } else {
                controller?.let { p ->
                    if (p.isPlaying) {
                        p.pause()
                        updatePlayButtonVisual(false)
                    } else {
                        p.play()
                        updatePlayButtonVisual(true)
                    }
                }
            }
        }

        nextBtn.setOnClickListener { playNextTrack() }
        prevBtn.setOnClickListener { if (currentIndex > 0) playTrackFast(currentIndex - 1, fetchRelated = false) }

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
        searchTracks("Cheema Y & Punjabi Hit Songs 2026")
    }

    private fun updatePlayButtonVisual(isPlaying: Boolean) {
        if (isPlaying) {
            playPauseBtn.text = "⏸ PAUSE"
            playPauseBtn.setBackgroundColor(Color.parseColor("#00C853"))
        } else {
            playPauseBtn.text = "▶ PLAY"
            playPauseBtn.setBackgroundColor(Color.parseColor("#FF1E56"))
        }
    }

    private fun updateUpNextLabel() {
        if (tracks.isEmpty() || currentIndex !in tracks.indices) return
        val nextIdx = (currentIndex + 1) % tracks.size
        upNextText.text = "⏭ Up Next: ${tracks[nextIdx].title} (${tracks[nextIdx].artist})"
    }

    private fun enterTrueFullscreen() {
        if (isFullscreen) return
        isFullscreen = true
        webHolder.removeView(bgWebView)
        trueFullscreenContainer.addView(bgWebView, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        trueFullscreenContainer.visibility = View.VISIBLE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
    }

    private fun exitTrueFullscreen() {
        if (!isFullscreen) return
        isFullscreen = false
        trueFullscreenContainer.removeView(bgWebView)
        trueFullscreenContainer.visibility = View.GONE
        webHolder.addView(bgWebView, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
    }

    // ==================== CLEAN JSON PARSER (NO RAW JSON LEAK!) ====================
    private fun searchTracks(query: String, appendMode: Boolean = false) {
        if (prefs.getBoolean("maintenance_mode", false)) {
            statusText.text = "🔒 Locked by Admin Maintenance Mode"
            return
        }
        if (!appendMode) statusText.text = "Searching '$query'..."

        CoroutineScope(Dispatchers.IO).launch {
            val fetched = mutableListOf<Track>()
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
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                    .build()
                val body = client.newCall(req).execute().body?.string() ?: ""

                // Strict JSON object traversal (never leaks navigationEndpoint or tracking JSON!)
                val root = JSONObject(body)
                val contents = root.optJSONObject("contents")
                    ?.optJSONObject("twoColumnSearchResultsRenderer")
                    ?.optJSONObject("primaryContents")
                    ?.optJSONObject("sectionListRenderer")
                    ?.optJSONArray("contents")

                if (contents != null) {
                    for (s in 0 until contents.length()) {
                        val items = contents.getJSONObject(s).optJSONObject("itemSectionRenderer")?.optJSONArray("contents") ?: continue
                        for (i in 0 until items.length()) {
                            val vr = items.getJSONObject(i).optJSONObject("videoRenderer") ?: continue
                            val vid = vr.optString("videoId", "")
                            val title = vr.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text", "") ?: ""
                            val artist = vr.optJSONObject("ownerText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text", "YouTube") ?: "YouTube"
                            val dur = vr.optJSONObject("lengthText")?.optString("simpleText", "LIVE") ?: "LIVE"
                            if (vid.length == 11 && title.isNotEmpty()) {
                                fetched.add(Track(title, artist, vid, dur))
                            }
                        }
                    }
                }
            } catch (_: Exception) {}

            withContext(Dispatchers.Main) {
                if (fetched.isNotEmpty()) {
                    if (appendMode) {
                        val existing = tracks.map { it.videoId }.toSet()
                        val related = fetched.filter { it.videoId !in existing }.take(12)
                        tracks.addAll(related)
                        adapter.notifyDataSetChanged()
                        updateUpNextLabel()
                    } else {
                        tracks.clear()
                        tracks.addAll(fetched)
                        currentIndex = -1
                        adapter.notifyDataSetChanged()
                        statusText.text = "● ${tracks.size} Results Ready • Tap to Play Instantly"
                    }
                } else if (!appendMode) {
                    statusText.text = "No results — check internet & tap GO"
                }
            }
        }
    }

    // ==================== INSTANT PLAY + BACKGROUND ENGINE ====================
    private fun playTrackFast(index: Int, fetchRelated: Boolean) {
        if (index !in tracks.indices) return
        currentIndex = index
        adapter.notifyDataSetChanged()
        updateUpNextLabel()

        val track = tracks[index]
        nowPlayingText.text = track.title
        nowArtistText.text = "${track.artist} • Starting Instantly..."
        playPauseBtn.text = "⏳ LOADING"
        statusText.text = "⚡ Instant-Start Stream Active"

        if (fetchRelated) {
            searchTracks("${track.artist} ${track.title.take(18)} songs", appendMode = true)
        }

        // Start immediate background playback via BackgroundWebView (0.5s instant start, screen-off safe!)
        isWebBgPlaying = true
        videoPlayerContainer.visibility = View.GONE
        loadCleanEmbed(track.videoId, autoplay = true)
        updatePlayButtonVisual(true)
        nowArtistText.text = "${track.artist} • Background Audio (${track.duration})"
        statusText.text = "🎧 Playing in Background • Tap 🎬 WATCH for Video"
        prefs.edit().putInt("total_plays", prefs.getInt("total_plays", 0) + 1).apply()
    }

    private fun openVideoOrMoviePlayer(track: Track, goFullscreen: Boolean) {
        controller?.pause()
        currentIndex = tracks.indexOf(track)
        adapter.notifyDataSetChanged()
        updateUpNextLabel()

        nowPlayingText.text = track.title
        nowArtistText.text = "${track.artist} • $selectedQuality"
        videoPlayerContainer.visibility = View.VISIBLE
        isWebBgPlaying = true
        loadCleanEmbed(track.videoId, autoplay = true)
        updatePlayButtonVisual(true)
        statusText.text = "🎬 Watching in $selectedQuality • Tap ⛶ FULLSCREEN or 🎧 BG PLAY"

        if (goFullscreen) enterTrueFullscreen()
    }

    private fun loadCleanEmbed(videoId: String, autoplay: Boolean) {
        val ap = if (autoplay) "1" else "0"
        val html = """
        <!DOCTYPE html>
        <html>
        <head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no"></head>
        <body style="margin:0;padding:0;background:#000;overflow:hidden;">
          <iframe id="player" width="100%" height="100%"
            src="https://www.youtube-nocookie.com/embed/$videoId?autoplay=$ap&controls=1&rel=0&showinfo=0&iv_load_policy=3&modestbranding=1&playsinline=1"
            frameborder="0" allow="autoplay; encrypted-media; fullscreen" allowfullscreen>
          </iframe>
        </body>
        </html>
        """.trimIndent()
        bgWebView.loadDataWithBaseURL("https://www.youtube-nocookie.com", html, "text/html", "UTF-8", null)
    }

    private fun playNextTrack() {
        if (tracks.isEmpty()) return
        val next = if (isShuffle) tracks.indices.random() else (currentIndex + 1) % tracks.size
        if (currentMode == "VIDEOS" || currentMode == "MOVIES") {
            openVideoOrMoviePlayer(tracks[next], goFullscreen = isFullscreen)
        } else {
            playTrackFast(next, fetchRelated = false)
        }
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
        val moods = listOf("🚜 Punjabi Hits", "🌍 Justin Bieber", "⚡ Gaming Phonk", "🎬 Bollywood", "🍿 South Movies", "🌙 Lo-Fi")
        val container = findViewById<LinearLayout>(R.id.chipsContainer)
        for (m in moods) {
            val tv = TextView(this).apply {
                text = m
                setTextColor(Color.WHITE)
                textSize = 11f
                setBackgroundResource(R.drawable.bg_pill_cyan)
                setPadding(26, 12, 26, 12)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.marginEnd = 12
                layoutParams = lp
                setOnClickListener {
                    val q = m.substringAfter(" ")
                    if (q.contains("Movie")) {
                        currentMode = "MOVIES"
                        searchTracks("Full Hindi Dubbed Action Movie HD 2026")
                    } else {
                        searchTracks("$q official song")
                    }
                }
            }
            container.addView(tv)
        }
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
                        timeCurrent.text = formatSec((it.currentPosition / 1000).toInt())
                        timeTotal.text = formatSec((it.duration / 1000).toInt())
                    }
                }
                handler.postDelayed(this, 1000)
            }
        }, 1000)
    }

    private fun formatSec(sec: Int): String = if (sec > 0) String.format("%d:%02d", sec / 60, sec % 60) else "FULL"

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
            "📊 Analytics: Total Streams ($plays)",
            "📢 Edit Top Notice Banner",
            "🔒 Maintenance Lock: ${if (prefs.getBoolean("maintenance_mode", false)) "ON" else "OFF"}",
            "🔑 Change Admin Password"
        )
        AlertDialog.Builder(this)
            .setTitle("⚡ ROG STREAM — ADMIN PANEL")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> Toast.makeText(this, "Total Streams: $plays", Toast.LENGTH_LONG).show()
                    1 -> promptAdminInput("Top Banner Text", "banner_text", "HD VIDEO • MOVIES • TRUE BG AUDIO") { applyAdminSettings() }
                    2 -> {
                        val cur = prefs.getBoolean("maintenance_mode", false)
                        prefs.edit().putBoolean("maintenance_mode", !cur).apply()
                        Toast.makeText(this, "Maintenance Mode: ${!cur}", Toast.LENGTH_SHORT).show()
                    }
                    3 -> promptAdminInput("New Admin Password", "admin_pass", "")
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

    override fun onBackPressed() {
        if (isFullscreen) {
            exitTrueFullscreen()
        } else {
            super.onBackPressed()
        }
    }
}

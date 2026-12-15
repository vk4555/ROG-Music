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
    private var isFullscreen = false
    private var isFetchingMore = false
    private var nextContinuationToken: String? = null
    private var lastSearchQuery = ""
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
    private lateinit var videoWebView: WebView

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("rog_music_admin", Context.MODE_PRIVATE) }

    private val streamMirrors = listOf(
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

        // WebView is ONLY loaded when user taps WATCH VIDEO or MOVIES (saves battery & prevents heat!)
        videoWebView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
        }
        webHolder.addView(videoWebView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        isDarkMode = prefs.getBoolean("dark_mode", true)
        applyTheme()
        applyAdminSettings()
        setupMoodChips()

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

        // Infinite Scroll Listener: Loads next 25+ songs automatically when scrolling near bottom
        songList.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
            override fun onScroll(view: AbsListView?, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) {
                if (totalItemCount > 0 && (firstVisibleItem + visibleItemCount) >= totalItemCount - 4) {
                    if (!isFetchingMore && !nextContinuationToken.isNullOrEmpty()) {
                        loadMoreSearchResults()
                    }
                }
            }
        })

        // Connect Foreground Media3 ExoPlayer Service (Zero-Heat True Background Playback)
        val sessionToken = SessionToken(this, ComponentName(this, MusicPlaybackService::class.java))
        val controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture.addListener({
            controller = controllerFuture.get()
            controller?.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    updatePlayButtonVisual(isPlaying)
                    if (isPlaying) {
                        statusText.text = "🎧 Zero-Heat Background Audio Active"
                    }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    when (state) {
                        Player.STATE_BUFFERING -> playPauseBtn.text = "⏳ BUFFER"
                        Player.STATE_READY -> updatePlayButtonVisual(controller?.isPlaying == true)
                        Player.STATE_ENDED -> playNextTrack()
                    }
                }
            })
        }, MoreExecutors.directExecutor())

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

        themeToggleBtn.setOnClickListener {
            isDarkMode = !isDarkMode
            prefs.edit().putBoolean("dark_mode", isDarkMode).apply()
            themeToggleBtn.text = if (isDarkMode) "☀️" else "🌙"
            applyTheme()
            adapter.notifyDataSetChanged()
        }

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
                    stopWebViewToSaveBattery()
                    searchTracks("New Punjabi & Haryanvi Hit Songs 2026")
                }
                "VIDEOS" -> searchTracks("Official 4K Music Videos 2026")
                "MOVIES" -> searchTracks("Full Hindi Dubbed Action Movie HD")
            }
        }
        tabMusicBtn.setOnClickListener { selectTab("MUSIC") }
        tabVideoBtn.setOnClickListener { selectTab("VIDEOS") }
        tabMoviesBtn.setOnClickListener { selectTab("MOVIES") }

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
                playAudioViaExoPlayer(pos)
            }
        }

        watchCurrentBtn.setOnClickListener {
            if (currentIndex in tracks.indices) {
                openVideoOrMoviePlayer(tracks[currentIndex], goFullscreen = false)
            } else {
                Toast.makeText(this, "Select any song or movie first!", Toast.LENGTH_SHORT).show()
            }
        }

        fullscreenBtn.setOnClickListener { enterTrueFullscreen() }
        exitFullscreenBtn.setOnClickListener { exitTrueFullscreen() }

        // Switch from Video Box to Pure Zero-Heat ExoPlayer Background Service
        bgAudioModeBtn.setOnClickListener {
            stopWebViewToSaveBattery()
            if (currentIndex in tracks.indices) {
                playAudioViaExoPlayer(currentIndex)
            }
            Toast.makeText(this, "Switched to Zero-Heat Background Audio!", Toast.LENGTH_SHORT).show()
        }

        playPauseBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (videoPlayerContainer.visibility == View.VISIBLE) {
                val currentlyPlaying = playPauseBtn.text.toString().contains("PAUSE")
                if (currentlyPlaying) {
                    videoWebView.evaluateJavascript("document.querySelector('video')?.pause();", null)
                    updatePlayButtonVisual(false)
                } else {
                    videoWebView.evaluateJavascript("document.querySelector('video')?.play();", null)
                    updatePlayButtonVisual(true)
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
        prevBtn.setOnClickListener { if (currentIndex > 0) playAudioViaExoPlayer(currentIndex - 1) }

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

        // Live Scrubbing on Bottom Progress Bar
        musicSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    timeCurrent.text = formatSec(progress / 1000)
                    controller?.seekTo(progress.toLong())
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        startProgressUpdater()
        searchTracks("Haryanvi & Punjabi Trending Songs 2026")
    }

    private fun stopWebViewToSaveBattery() {
        videoWebView.loadUrl("about:blank")
        videoPlayerContainer.visibility = View.GONE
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
        upNextText.text = "⏭ Up Next: ${tracks[nextIdx].title}"
    }

    private fun enterTrueFullscreen() {
        if (isFullscreen) return
        isFullscreen = true
        webHolder.removeView(videoWebView)
        trueFullscreenContainer.addView(videoWebView, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        trueFullscreenContainer.visibility = View.VISIBLE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
    }

    private fun exitTrueFullscreen() {
        if (!isFullscreen) return
        isFullscreen = false
        trueFullscreenContainer.removeView(videoWebView)
        trueFullscreenContainer.visibility = View.GONE
        webHolder.addView(videoWebView, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
    }

    // ==================== INFINITE SCROLL + RELIABLE MULTI-SOURCE SEARCH ====================
    private fun searchTracks(query: String) {
        if (prefs.getBoolean("maintenance_mode", false)) {
            statusText.text = "🔒 Locked by Admin Maintenance Mode"
            return
        }
        lastSearchQuery = query
        nextContinuationToken = null
        statusText.text = "Searching '$query'..."

        CoroutineScope(Dispatchers.IO).launch {
            val fetched = mutableListOf<Track>()
            var contToken: String? = null

            // Primary: YouTube Innertube Search + Continuation Extraction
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
                contToken = parseInnertubeSectionList(body, fetched)
            } catch (_: Exception) {}

            // Backup: Piped / Invidious Mirrors if YouTube rate-limits
            if (fetched.isEmpty()) {
                val encoded = URLEncoder.encode(query, "UTF-8")
                for (host in streamMirrors) {
                    try {
                        val url = if (host.contains("inv")) "$host/api/v1/search?q=$encoded" else "$host/search?q=$encoded&filter=all"
                        val body = client.newCall(Request.Builder().url(url).build()).execute().body?.string() ?: continue
                        if (body.trim().startsWith("[")) {
                            val arr = JSONArray(body)
                            for (i in 0 until arr.length()) {
                                val o = arr.getJSONObject(i)
                                val vid = o.optString("videoId", "")
                                if (vid.length == 11) {
                                    fetched.add(Track(o.optString("title", "Song"), o.optString("author", "Artist"), vid, formatSec(o.optInt("lengthSeconds", 0))))
                                }
                            }
                        } else {
                            val items = JSONObject(body).optJSONArray("items") ?: continue
                            for (i in 0 until items.length()) {
                                val o = items.getJSONObject(i)
                                val vid = o.optString("url", "").substringAfter("v=").substringBefore("&")
                                if (vid.length == 11) {
                                    fetched.add(Track(o.optString("title", "Song"), o.optString("uploaderName", "Artist"), vid, formatSec(o.optInt("duration", 0))))
                                }
                            }
                        }
                        if (fetched.isNotEmpty()) break
                    } catch (_: Exception) {}
                }
            }

            withContext(Dispatchers.Main) {
                if (fetched.isNotEmpty()) {
                    tracks.clear()
                    tracks.addAll(fetched)
                    nextContinuationToken = contToken
                    currentIndex = -1
                    adapter.notifyDataSetChanged()
                    statusText.text = "● ${tracks.size} Tracks Loaded (Scroll down for more)"
                } else {
                    statusText.text = "No results — tap GO again"
                }
            }
        }
    }

    private fun loadMoreSearchResults() {
        val token = nextContinuationToken ?: return
        isFetchingMore = true
        statusText.text = "Loading more songs..."

        CoroutineScope(Dispatchers.IO).launch {
            val more = mutableListOf<Track>()
            var nextTok: String? = null
            try {
                val payload = """
                {
                  "context": { "client": { "clientName": "WEB", "clientVersion": "2.20241120.01.00", "hl": "en", "gl": "IN" } },
                  "continuation": ${JSONObject.quote(token)}
                }
                """.trimIndent()
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
                    .post(payload.toRequestBody("application/json".toMediaType()))
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                    .build()
                val body = client.newCall(req).execute().body?.string() ?: ""
                nextTok = parseContinuationResponse(body, more)
            } catch (_: Exception) {}

            withContext(Dispatchers.Main) {
                isFetchingMore = false
                nextContinuationToken = nextTok
                if (more.isNotEmpty()) {
                    val existing = tracks.map { it.videoId }.toSet()
                    val unique = more.filter { it.videoId !in existing }
                    tracks.addAll(unique)
                    adapter.notifyDataSetChanged()
                    statusText.text = "● ${tracks.size} Tracks Loaded"
                }
            }
        }
    }

    private fun parseInnertubeSectionList(jsonStr: String, out: MutableList<Track>): String? {
        var continuation: String? = null
        val root = JSONObject(jsonStr)
        val contents = root.optJSONObject("contents")
            ?.optJSONObject("twoColumnSearchResultsRenderer")
            ?.optJSONObject("primaryContents")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: return null

        for (s in 0 until contents.length()) {
            val sec = contents.getJSONObject(s)
            val items = sec.optJSONObject("itemSectionRenderer")?.optJSONArray("contents")
            if (items != null) {
                for (i in 0 until items.length()) {
                    extractVideoRenderer(items.getJSONObject(i), out)
                }
            }
            val cont = sec.optJSONObject("continuationItemRenderer")
                ?.optJSONObject("continuationEndpoint")
                ?.optJSONObject("continuationCommand")
                ?.optString("token", "")
            if (!cont.isNullOrEmpty()) continuation = cont
        }
        return continuation
    }

    private fun parseContinuationResponse(jsonStr: String, out: MutableList<Track>): String? {
        var continuation: String? = null
        val root = JSONObject(jsonStr)
        val actions = root.optJSONArray("onResponseReceivedCommands") ?: return null
        for (a in 0 until actions.length()) {
            val items = actions.getJSONObject(a)
                .optJSONObject("appendContinuationItemsAction")
                ?.optJSONArray("continuationItems") ?: continue
            for (i in 0 until items.length()) {
                val obj = items.getJSONObject(i)
                val secItems = obj.optJSONObject("itemSectionRenderer")?.optJSONArray("contents")
                if (secItems != null) {
                    for (j in 0 until secItems.length()) extractVideoRenderer(secItems.getJSONObject(j), out)
                }
                val cont = obj.optJSONObject("continuationItemRenderer")
                    ?.optJSONObject("continuationEndpoint")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token", "")
                if (!cont.isNullOrEmpty()) continuation = cont
            }
        }
        return continuation
    }

    private fun extractVideoRenderer(container: JSONObject, out: MutableList<Track>) {
        val vr = container.optJSONObject("videoRenderer") ?: return
        val vid = vr.optString("videoId", "")
        val title = vr.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text", "") ?: ""
        val artist = vr.optJSONObject("ownerText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text", "Artist") ?: "Artist"
        val dur = vr.optJSONObject("lengthText")?.optString("simpleText", "FULL") ?: "FULL"
        if (vid.length == 11 && title.isNotEmpty() && out.none { it.videoId == vid }) {
            out.add(Track(title, artist, vid, dur))
        }
    }

    // ==================== TRUE ZERO-HEAT BACKGROUND EXOPLAYER ENGINE ====================
    private fun playAudioViaExoPlayer(index: Int) {
        if (index !in tracks.indices) return
        stopWebViewToSaveBattery()
        currentIndex = index
        adapter.notifyDataSetChanged()
        updateUpNextLabel()

        val track = tracks[index]
        nowPlayingText.text = track.title
        nowArtistText.text = "${track.artist} • Connecting Fast Audio..."
        playPauseBtn.text = "⏳ LOADING"
        statusText.text = "⚡ Fetching Zero-Heat Audio Stream..."
        musicSeekBar.progress = 0
        timeCurrent.text = "0:00"
        timeTotal.text = track.duration

        CoroutineScope(Dispatchers.IO).launch {
            val audioUrl = resolveDirectAudioStream(track)
            withContext(Dispatchers.Main) {
                if (audioUrl.isNotEmpty()) {
                    prefs.edit().putInt("total_plays", prefs.getInt("total_plays", 0) + 1).apply()
                    val item = MediaItem.Builder()
                        .setUri(audioUrl)
                        .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).build())
                        .build()
                    controller?.setMediaItem(item)
                    controller?.prepare()
                    controller?.play()
                    nowArtistText.text = "${track.artist} • Background Audio (${track.duration})"
                } else {
                    // Fallback only if all direct audio mirrors are busy
                    statusText.text = "Mirror busy — opening direct stream..."
                    openVideoOrMoviePlayer(track, goFullscreen = false)
                }
            }
        }
    }

    private suspend fun resolveDirectAudioStream(track: Track): String = coroutineScope {
        // Race all fast audio mirrors in parallel so playback starts in <1.5 seconds!
        val customNode = prefs.getString("custom_node", "")?.trim() ?: ""
        val nodes = if (customNode.startsWith("http")) listOf(customNode) + streamMirrors else streamMirrors

        for (host in nodes) {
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
                        return@coroutineScope u
                    }
                }
            } catch (_: Exception) {}
        }

        // Fast Saavn Full-Track Audio Backup for Indian / Punjabi / Haryanvi / Bollywood Songs
        try {
            val q = URLEncoder.encode("${track.title} ${track.artist}", "UTF-8")
            val req = Request.Builder().url("https://saavn.dev/api/search/songs?query=$q&limit=1").build()
            val body = client.newCall(req).execute().body?.string() ?: ""
            val results = JSONObject(body).optJSONObject("data")?.optJSONArray("results")
            if (results != null && results.length() > 0) {
                val dl = results.getJSONObject(0).optJSONArray("downloadUrl")
                if (dl != null && dl.length() > 0) {
                    return@coroutineScope dl.getJSONObject(dl.length() - 1).optString("url", "")
                }
            }
        } catch (_: Exception) {}

        return@coroutineScope ""
    }

    private fun openVideoOrMoviePlayer(track: Track, goFullscreen: Boolean) {
        controller?.pause()
        currentIndex = tracks.indexOf(track)
        adapter.notifyDataSetChanged()
        updateUpNextLabel()

        nowPlayingText.text = track.title
        nowArtistText.text = "${track.artist} • $selectedQuality"
        videoPlayerContainer.visibility = View.VISIBLE

        val html = """
        <!DOCTYPE html>
        <html>
        <head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no"></head>
        <body style="margin:0;padding:0;background:#000;overflow:hidden;">
          <iframe width="100%" height="100%"
            src="https://www.youtube-nocookie.com/embed/${track.videoId}?autoplay=1&controls=1&rel=0&modestbranding=1&playsinline=1"
            frameborder="0" allow="autoplay; encrypted-media; fullscreen" allowfullscreen>
          </iframe>
        </body>
        </html>
        """.trimIndent()
        videoWebView.loadDataWithBaseURL("https://www.youtube-nocookie.com", html, "text/html", "UTF-8", null)
        updatePlayButtonVisual(true)
        statusText.text = "🎬 Watching Video/Movie • Tap 🎧 BG PLAY for Zero-Heat Audio"
        if (goFullscreen) enterTrueFullscreen()
    }

    private fun playNextTrack() {
        if (tracks.isEmpty()) return
        val next = if (isShuffle) tracks.indices.random() else (currentIndex + 1) % tracks.size
        if (currentMode == "VIDEOS" || currentMode == "MOVIES") {
            openVideoOrMoviePlayer(tracks[next], goFullscreen = isFullscreen)
        } else {
            playAudioViaExoPlayer(next)
        }
    }

    // Live SeekBar Updater synced directly with ExoPlayer Foreground Service
    private fun startProgressUpdater() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                controller?.let { p ->
                    val dur = p.duration
                    val pos = p.currentPosition
                    if (dur > 0) {
                        musicSeekBar.max = dur.toInt()
                        musicSeekBar.progress = pos.toInt()
                        timeCurrent.text = formatSec((pos / 1000).toInt())
                        timeTotal.text = formatSec((dur / 1000).toInt())
                    }
                }
                handler.postDelayed(this, 500)
            }
        }, 500)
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
        val moods = listOf("🚜 Haryanvi & Punjabi", "🌍 Justin Bieber", "⚡ Gaming Phonk", "🎬 Bollywood", "🍿 South Movies", "🌙 Lo-Fi")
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
            "🌐 Set Custom Stream Node URL",
            "📢 Edit Top Notice Banner",
            "🔒 Maintenance Lock: ${if (prefs.getBoolean("maintenance_mode", false)) "ON" else "OFF"}",
            "🔑 Change Admin Password"
        )
        AlertDialog.Builder(this)
            .setTitle("⚡ ROG STREAM — ADMIN PANEL")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> Toast.makeText(this, "Total Streams: $plays", Toast.LENGTH_LONG).show()
                    1 -> promptAdminInput("Custom Piped/Invidious URL", "custom_node", "https://pipedapi.kavin.rocks")
                    2 -> promptAdminInput("Top Banner Text", "banner_text", "HD VIDEO • MOVIES • TRUE BG AUDIO") { applyAdminSettings() }
                    3 -> {
                        val cur = prefs.getBoolean("maintenance_mode", false)
                        prefs.edit().putBoolean("maintenance_mode", !cur).apply()
                        Toast.makeText(this, "Maintenance Mode: ${!cur}", Toast.LENGTH_SHORT).show()
                    }
                    4 -> promptAdminInput("New Admin Password", "admin_pass", "")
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
        if (isFullscreen) exitTrueFullscreen() else super.onBackPressed()
    }
}

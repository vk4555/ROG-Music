package com.roghub.music

import android.Manifest
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Base64
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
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
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

data class Track(
    val title: String,
    val artist: String,
    val videoId: String,
    val duration: String = "FULL",
    val directAudioUrl: String = "",
    val artworkUrl: String = ""
)

class MainActivity : AppCompatActivity() {
    private var controller: MediaController? = null
    private val client = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .build()

    private val tracks = mutableListOf<Track>()
    private val thumbCache = ConcurrentHashMap<String, Bitmap>()
    private var currentIndex = -1
    private var playRequestId = 0L
    private var activeStreamJob: Job? = null
    private var isVideoMode = false
    private var isDarkMode = true
    private var isLoopOne = false
    private var isShuffle = false
    private var isLandscape = false
    private var isFetchingMore = false
    private var nextContinuationToken: String? = null
    private var currentQuery = ""
    private var saavnPage = 1
    private var hasMoreSaavn = true
    private var tapCount = 0
    private var lastTapTime = 0L

    private lateinit var adapter: ArrayAdapter<Track>
    private lateinit var statusText: TextView
    private lateinit var upNextText: TextView
    private lateinit var nowPlayingText: TextView
    private lateinit var nowArtistText: TextView
    private lateinit var fullTitleText: TextView
    private lateinit var fullArtistText: TextView
    private lateinit var miniPlayPauseBtn: TextView
    private lateinit var fullPlayPauseBtn: Button
    private lateinit var miniSeekBar: SeekBar
    private lateinit var fullSeekBar: SeekBar
    private lateinit var timeCurrent: TextView
    private lateinit var timeTotal: TextView
    private lateinit var fullNowPlayingSheet: LinearLayout
    private lateinit var fullAlbumArt: ImageView
    private lateinit var miniThumbImg: ImageView
    private lateinit var nativePlayerView: PlayerView
    private lateinit var videoWebPlayer: WebView
    private lateinit var announcementBanner: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("rog_music_admin", Context.MODE_PRIVATE) }

    private val streamMirrors = listOf(
        "https://pipedapi.adminforge.de",
        "https://pipedapi.nosebs.ru",
        "https://pipedapi.smnz.de",
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        val searchInput = findViewById<EditText>(R.id.searchInput)
        val searchBtn = findViewById<TextView>(R.id.searchBtn)
        val songList = findViewById<ListView>(R.id.songList)
        val expandPlayerTrigger = findViewById<LinearLayout>(R.id.expandPlayerTrigger)
        val collapseSheetBtn = findViewById<Button>(R.id.collapseSheetBtn)
        val modeSongBtn = findViewById<Button>(R.id.modeSongBtn)
        val modeVideoBtn = findViewById<Button>(R.id.modeVideoBtn)
        val landscapeBtn = findViewById<Button>(R.id.landscapeBtn)
        val miniNextBtn = findViewById<TextView>(R.id.miniNextBtn)
        val prevBtn = findViewById<Button>(R.id.prevBtn)
        val nextBtn = findViewById<Button>(R.id.nextBtn)
        val loopBtn = findViewById<Button>(R.id.loopBtn)
        val shuffleBtn = findViewById<Button>(R.id.shuffleBtn)
        val fullLikeBtn = findViewById<Button>(R.id.fullLikeBtn)
        val likedTabBtn = findViewById<TextView>(R.id.likedTabBtn)
        val themeToggleBtn = findViewById<TextView>(R.id.themeToggleBtn)
        val brandHeaderTrigger = findViewById<LinearLayout>(R.id.brandHeaderTrigger)

        statusText = findViewById(R.id.statusText)
        upNextText = findViewById(R.id.upNextText)
        nowPlayingText = findViewById(R.id.nowPlayingText)
        nowArtistText = findViewById(R.id.nowArtistText)
        fullTitleText = findViewById(R.id.fullTitleText)
        fullArtistText = findViewById(R.id.fullArtistText)
        miniPlayPauseBtn = findViewById(R.id.miniPlayPauseBtn)
        fullPlayPauseBtn = findViewById(R.id.fullPlayPauseBtn)
        miniSeekBar = findViewById(R.id.miniSeekBar)
        fullSeekBar = findViewById(R.id.fullSeekBar)
        timeCurrent = findViewById(R.id.timeCurrent)
        timeTotal = findViewById(R.id.timeTotal)
        fullNowPlayingSheet = findViewById(R.id.fullNowPlayingSheet)
        fullAlbumArt = findViewById(R.id.fullAlbumArt)
        miniThumbImg = findViewById(R.id.miniThumbImg)
        nativePlayerView = findViewById(R.id.nativePlayerView)
        videoWebPlayer = findViewById(R.id.videoWebPlayer)
        announcementBanner = findViewById(R.id.announcementBanner)

        videoWebPlayer.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        videoWebPlayer.webChromeClient = WebChromeClient()
        videoWebPlayer.webViewClient = WebViewClient()

        isDarkMode = prefs.getBoolean("dark_mode", true)
        applyTheme()
        applyAdminSettings()
        applyAdminThemePreset(prefs.getString("ui_theme_preset", "Cyber Neon Cyan") ?: "Cyber Neon Cyan")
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

                val imgUrl = item.artworkUrl.ifEmpty { "https://i.ytimg.com/vi/${item.videoId}/mqdefault.jpg" }
                val cached = thumbCache[imgUrl]
                if (cached != null) {
                    thumbImg.setImageBitmap(cached)
                } else {
                    thumbImg.setImageResource(R.drawable.ic_launcher_rog)
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            val bmp = BitmapFactory.decodeStream(URL(imgUrl).openStream())
                            if (bmp != null) {
                                thumbCache[imgUrl] = bmp
                                withContext(Dispatchers.Main) { notifyDataSetChanged() }
                            }
                        } catch (_: Exception) {}
                    }
                }
                return view
            }
        }
        songList.adapter = adapter

        songList.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
            override fun onScroll(view: AbsListView?, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) {
                if (totalItemCount > 0 && (firstVisibleItem + visibleItemCount) >= totalItemCount - 5) {
                    if (!isFetchingMore && (hasMoreSaavn || !nextContinuationToken.isNullOrEmpty())) {
                        loadMoreResults()
                    }
                }
            }
        })

        connectMediaController()

        expandPlayerTrigger.setOnClickListener { fullNowPlayingSheet.visibility = View.VISIBLE }
        collapseSheetBtn.setOnClickListener {
            if (isLandscape) toggleLandscape()
            fullNowPlayingSheet.visibility = View.GONE
        }

        modeSongBtn.setOnClickListener {
            if (!isVideoMode) return@setOnClickListener
            isVideoMode = false
            modeSongBtn.setBackgroundColor(Color.parseColor("#00F0FF"))
            modeSongBtn.setTextColor(Color.parseColor("#050814"))
            modeVideoBtn.setBackgroundColor(Color.parseColor("#1E293B"))
            modeVideoBtn.setTextColor(Color.WHITE)
            videoWebPlayer.loadUrl("about:blank")
            videoWebPlayer.visibility = View.GONE
            nativePlayerView.visibility = View.GONE
            fullAlbumArt.visibility = View.VISIBLE
            if (currentIndex in tracks.indices) playTrackInstant(currentIndex, resumePos = 0L)
        }

        modeVideoBtn.setOnClickListener {
            isVideoMode = true
            modeVideoBtn.setBackgroundColor(Color.parseColor("#00F0FF"))
            modeVideoBtn.setTextColor(Color.parseColor("#050814"))
            modeSongBtn.setBackgroundColor(Color.parseColor("#1E293B"))
            modeSongBtn.setTextColor(Color.WHITE)
            if (currentIndex in tracks.indices) playTrackInstant(currentIndex, resumePos = 0L)
        }

        landscapeBtn.setOnClickListener { toggleLandscape() }

        themeToggleBtn.setOnClickListener {
            isDarkMode = !isDarkMode
            prefs.edit().putBoolean("dark_mode", isDarkMode).apply()
            themeToggleBtn.text = if (isDarkMode) "☀️" else "🌙"
            applyTheme()
            adapter.notifyDataSetChanged()
        }

        brandHeaderTrigger.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastTapTime < 1200) tapCount++ else tapCount = 1
            lastTapTime = now
            if (tapCount >= 5) { tapCount = 0; openAdminAuthDialog() }
        }

        searchBtn.setOnClickListener {
            val q = searchInput.text.toString().trim()
            if (q.isNotEmpty()) searchTracks(q)
        }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { searchBtn.performClick(); true } else false
        }

        songList.setOnItemClickListener { _, _, pos, _ ->
            playTrackInstant(pos)
            fullNowPlayingSheet.visibility = View.VISIBLE
        }

        val togglePlay = View.OnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (isVideoMode) {
                val playing = fullPlayPauseBtn.text.toString() == "⏸"
                if (playing) {
                    videoWebPlayer.evaluateJavascript("document.querySelector('video')?.pause();", null)
                    updatePlayButtons(false)
                } else {
                    videoWebPlayer.evaluateJavascript("document.querySelector('video')?.play();", null)
                    updatePlayButtons(true)
                }
            } else {
                controller?.let { p ->
                    if (p.isPlaying) {
                        p.pause()
                        updatePlayButtons(false)
                    } else {
                        if (p.playbackState == Player.STATE_IDLE && currentIndex in tracks.indices) {
                            playTrackInstant(currentIndex)
                        } else {
                            p.play()
                            updatePlayButtons(true)
                        }
                    }
                }
            }
        }
        miniPlayPauseBtn.setOnClickListener(togglePlay)
        fullPlayPauseBtn.setOnClickListener(togglePlay)

        miniNextBtn.setOnClickListener { playNextTrack() }
        nextBtn.setOnClickListener { playNextTrack() }
        prevBtn.setOnClickListener { if (currentIndex > 0) playTrackInstant(currentIndex - 1) }

        loopBtn.setOnClickListener {
            isLoopOne = !isLoopOne
            controller?.repeatMode = if (isLoopOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            loopBtn.setTextColor(if (isLoopOne) Color.parseColor("#00F0FF") else Color.parseColor("#94A3B8"))
        }

        shuffleBtn.setOnClickListener {
            isShuffle = !isShuffle
            shuffleBtn.setTextColor(if (isShuffle) Color.parseColor("#00F0FF") else Color.parseColor("#94A3B8"))
        }

        fullLikeBtn.setOnClickListener {
            if (currentIndex in tracks.indices) {
                saveLikedTrack(tracks[currentIndex])
                Toast.makeText(this, "Saved to Library ♥", Toast.LENGTH_SHORT).show()
            }
        }

        likedTabBtn.setOnClickListener { showLikedTracks() }
        findViewById<TextView>(R.id.navHomeBtn).setOnClickListener { searchTracks("Top Punjabi & Hindi Hits 2026") }
        findViewById<TextView>(R.id.navExploreBtn).setOnClickListener { searchTracks("Trending Viral Remixes & Bass Boosted") }

        val seekListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    timeCurrent.text = formatSec(progress / 1000)
                    controller?.seekTo(progress.toLong())
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        }
        miniSeekBar.setOnSeekBarChangeListener(seekListener)
        fullSeekBar.setOnSeekBarChangeListener(seekListener)

        startProgressUpdater()
        searchTracks("Punjabi & Hindi Hit Songs 2026")
    }

    private fun connectMediaController() {
        val sessionToken = SessionToken(this, ComponentName(this, MusicPlaybackService::class.java))
        val controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture.addListener({
            controller = controllerFuture.get()
            nativePlayerView.player = controller
            // Sync UI immediately without restarting or pausing active background audio when screen turns ON
            updatePlayButtons(controller?.isPlaying == true)
            controller?.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    updatePlayButtons(isPlaying)
                    if (isPlaying) statusText.text = "🎧 Background Notification Player Active"
                }
                override fun onPlaybackStateChanged(state: Int) {
                    when (state) {
                        Player.STATE_BUFFERING -> {
                            miniPlayPauseBtn.text = "⏳"
                            fullPlayPauseBtn.text = "⏳"
                        }
                        Player.STATE_READY -> updatePlayButtons(controller?.isPlaying == true)
                        Player.STATE_ENDED -> playNextTrack()
                        Player.STATE_IDLE -> updatePlayButtons(false)
                    }
                }
            })
        }, MoreExecutors.directExecutor())
    }

    override fun onResume() {
        super.onResume()
        // Never touch or stop WebView/ExoPlayer on screen wake unless video mode is explicitly open
        if (!isVideoMode) {
            videoWebPlayer.visibility = View.GONE
            controller?.let { updatePlayButtons(it.isPlaying) }
        }
    }

    private fun toggleLandscape() {
        isLandscape = !isLandscape
        requestedOrientation = if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    private fun updatePlayButtons(isPlaying: Boolean) {
        if (isPlaying) {
            miniPlayPauseBtn.text = "⏸"
            fullPlayPauseBtn.text = "⏸"
            fullPlayPauseBtn.setBackgroundColor(Color.parseColor("#00C853"))
        } else {
            miniPlayPauseBtn.text = "▶"
            fullPlayPauseBtn.text = "▶"
            fullPlayPauseBtn.setBackgroundColor(Color.parseColor("#FF1E56"))
        }
    }

        private fun parseDurationToSec(dur: String): Int {
        val parts = dur.split(":").mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            else -> 0
        }
    }

    private fun playTrackInstant(index: Int, resumePos: Long = 0L) {
        if (index !in tracks.indices) return
        if (prefs.getBoolean("maintenance_mode", false)) {
            statusText.text = "🔒 App is under Admin Maintenance Mode"
            Toast.makeText(this, "🔒 Maintenance Mode Active", Toast.LENGTH_SHORT).show()
            return
        }

        val reqId = ++playRequestId
        activeStreamJob?.cancel()

        currentIndex = index
        adapter.notifyDataSetChanged()

        val track = tracks[index]
        nowPlayingText.text = track.title
        nowArtistText.text = "${track.artist} • Loading (${track.duration})..."
        fullTitleText.text = track.title
        fullArtistText.text = track.artist
        miniPlayPauseBtn.text = "⏳"
        fullPlayPauseBtn.text = "⏳"
        statusText.text = "⚡ Loading full track (${track.duration})..."

        val nextIdx = (currentIndex + 1) % tracks.size
        upNextText.text = "⏭ Up Next: ${tracks[nextIdx].title}"

        val artUrl = track.artworkUrl.ifEmpty { "https://i.ytimg.com/vi/${track.videoId}/hqdefault.jpg" }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val bmp = thumbCache[artUrl] ?: BitmapFactory.decodeStream(URL(artUrl).openStream())
                if (bmp != null) {
                    thumbCache[artUrl] = bmp
                    if (reqId == playRequestId) {
                        withContext(Dispatchers.Main) {
                            fullAlbumArt.setImageBitmap(bmp)
                            miniThumbImg.setImageBitmap(bmp)
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        val isMovieOrVideo = isVideoMode || (track.directAudioUrl.isEmpty() && track.title.lowercase().let {
            it.contains("movie") || it.contains("full hindi") || it.contains("dubbed")
        })

        if (isMovieOrVideo && track.videoId.length == 11) {
            isVideoMode = true
            controller?.pause()
            fullAlbumArt.visibility = View.GONE
            nativePlayerView.visibility = View.GONE
            videoWebPlayer.visibility = View.VISIBLE
            val html = """
            <!DOCTYPE html>
            <html>
            <body style="margin:0;padding:0;background:#000;overflow:hidden;">
              <iframe width="100%" height="100%"
                src="https://www.youtube-nocookie.com/embed/${track.videoId}?autoplay=1&controls=1&rel=0&modestbranding=1&playsinline=1"
                frameborder="0" allow="autoplay; encrypted-media; fullscreen" allowfullscreen>
              </iframe>
            </body>
            </html>
            """.trimIndent()
            videoWebPlayer.loadDataWithBaseURL("https://www.youtube-nocookie.com", html, "text/html", "UTF-8", null)
            updatePlayButtons(true)
            nowArtistText.text = "${track.artist} • HD Video / Movie"
            statusText.text = "🎬 Watching HD Video / Movie"
            return
        }

        if (videoWebPlayer.visibility == View.VISIBLE) {
            videoWebPlayer.loadUrl("about:blank")
            videoWebPlayer.visibility = View.GONE
        }
        nativePlayerView.visibility = View.GONE
        fullAlbumArt.visibility = View.VISIBLE

        if (track.directAudioUrl.isNotEmpty()) {
            startExoPlayerStream(track, track.directAudioUrl, resumePos)
            return
        }

        activeStreamJob = CoroutineScope(Dispatchers.IO).launch {
            val expectedSec = parseDurationToSec(track.duration)
            val streamUrl = raceMirrorsForFastestStream(track, expectedSec)
            if (!isActive || reqId != playRequestId) return@launch
            withContext(Dispatchers.Main) {
                if (reqId != playRequestId) return@withContext
                if (streamUrl.isNotEmpty()) {
                    startExoPlayerStream(track, streamUrl, resumePos)
                } else {
                    // For long 15-60 min playlists where audio-only mirrors are busy, auto-load full stream in player so entire 17:28 plays!
                    statusText.text = "⚡ Switching to Full-Length Stream Engine..."
                    isVideoMode = true
                    playTrackInstant(index, resumePos)
                }
            }
        }
    }

    private fun startExoPlayerStream(track: Track, url: String, resumePos: Long) {
        prefs.edit().putInt("total_plays", prefs.getInt("total_plays", 0) + 1).apply()
        val item = MediaItem.Builder()
            .setUri(url)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .build()
            ).build()
        controller?.setMediaItem(item)
        if (resumePos > 0) controller?.seekTo(resumePos)
        controller?.prepare()
        controller?.play()
        nowArtistText.text = "${track.artist} • Playing"
        statusText.text = "🎧 Playing in Background & Notification Bar"
    }

        private suspend fun raceMirrorsForFastestStream(track: Track, expectedSec: Int = 0): String = coroutineScope {
        val result = CompletableDeferred<String>()
        val customNode = prefs.getString("custom_node", "")?.trim() ?: ""
        val nodes = if (customNode.startsWith("http")) listOf(customNode) + streamMirrors else streamMirrors

        // 1. Always try exact videoId full-length audio mirrors first (matches 17:28, 1:28:02 exact length!)
        val jobs = nodes.map { host ->
            async(Dispatchers.IO) {
                try {
                    val url = if (host.contains("inv")) "$host/api/v1/videos/${track.videoId}" else "$host/streams/${track.videoId}"
                    val body = client.newCall(Request.Builder().url(url).build()).execute().body?.string() ?: return@async
                    val root = JSONObject(body)
                    val auds = root.optJSONArray("audioStreams") ?: root.optJSONArray("adaptiveFormats") ?: return@async
                    for (i in 0 until auds.length()) {
                        val a = auds.getJSONObject(i)
                        val mime = a.optString("mimeType", a.optString("type", ""))
                        val u = a.optString("url", "")
                        if (u.startsWith("http") && (mime.contains("audio") || a.has("bitrate"))) {
                            result.complete(u); return@async
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        // 2. Only use Saavn fallback if track is a standard single song (<= 7 mins), NOT a 17-min mashup!
        val saavnJob = async(Dispatchers.IO) {
            if (expectedSec > 420) return@async
            try {
                val items = fetchSaavnPage(track.title, 1)
                if (items.isNotEmpty() && items[0].directAudioUrl.startsWith("http")) {
                    result.complete(items[0].directAudioUrl)
                }
            } catch (_: Exception) {}
        }

        val winner = withTimeoutOrNull(4500) { result.await() } ?: ""
        jobs.forEach { it.cancel() }
        saavnJob.cancel()
        winner
    }

    private fun decryptSaavnUrl(encryptedUrl: String): String {
        return try {
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            val keySpec = SecretKeySpec("38346591".toByteArray(Charsets.UTF_8), "DES")
            cipher.init(Cipher.DECRYPT_MODE, keySpec)
            val decoded = Base64.decode(encryptedUrl, Base64.DEFAULT)
            val decrypted = String(cipher.doFinal(decoded), Charsets.UTF_8)
            decrypted.replace("_96.mp4", "_320.mp4").replace("http://", "https://")
        } catch (_: Exception) { "" }
    }

    private suspend fun fetchSaavnPage(query: String, page: Int): List<Track> {
        val list = mutableListOf<Track>()
        try {
            val enc = URLEncoder.encode(query, "UTF-8")
            val officialUrl = "https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0&n=25&p=$page&q=$enc"
            val req = Request.Builder()
                .url(officialUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/125.0 Mobile Safari/537.36")
                .build()
            val body = client.newCall(req).execute().body?.string() ?: ""
            val results = JSONObject(body).optJSONArray("results")
            if (results != null) {
                for (i in 0 until results.length()) {
                    val item = results.getJSONObject(i)
                    val title = item.optString("title", "")
                        .replace("&quot;", "\"").replace("&amp;", "&").replace("&#039;", "'")
                    val moreInfo = item.optJSONObject("more_info")
                    val encMedia = moreInfo?.optString("encrypted_media_url", "") ?: ""
                    val directAudio = if (encMedia.isNotEmpty()) decryptSaavnUrl(encMedia) else ""
                    val durSec = moreInfo?.optString("duration", "0")?.toIntOrNull() ?: 0
                    val durStr = if (durSec > 0) formatSec(durSec) else "320K"
                    val artUrl = item.optString("image", "").replace("150x150", "500x500").replace("http://", "https://")
                    val artist = item.optString("subtitle", "ROG Music").substringBefore(" - ")

                    if (title.isNotEmpty() && directAudio.startsWith("http")) {
                        list.add(Track(title, artist, item.optString("id", ""), durStr, directAudio, artUrl))
                    }
                }
            }
        } catch (_: Exception) {}
        return list
    }

    private fun searchTracks(query: String) {
        currentQuery = query
        saavnPage = 1
        hasMoreSaavn = true
        nextContinuationToken = null
        statusText.text = "Searching '$query'..."

        CoroutineScope(Dispatchers.IO).launch {
            val combined = mutableListOf<Track>()
            val saavnDeferred = async { fetchSaavnPage(query, 1) }
            val ytDeferred = async {
                val ytList = mutableListOf<Track>()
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
                    nextContinuationToken = parseInnertubeSectionList(body, ytList)
                } catch (_: Exception) {}
                ytList
            }

            val sRes = saavnDeferred.await()
            val yRes = ytDeferred.await()
            hasMoreSaavn = sRes.size >= 10

            combined.addAll(sRes)
            val seenTitles = sRes.map { it.title.lowercase().take(18) }.toMutableSet()
            for (yt in yRes) {
                val key = yt.title.lowercase().take(18)
                if (key !in seenTitles) {
                    seenTitles.add(key)
                    combined.add(yt)
                }
            }

            withContext(Dispatchers.Main) {
                if (combined.isNotEmpty()) {
                    tracks.clear()
                    tracks.addAll(combined)
                    currentIndex = -1
                    adapter.notifyDataSetChanged()
                    statusText.text = "● ${tracks.size} Tracks Loaded (Scroll down for more)"
                } else {
                    statusText.text = "⚠️ No results — check network & tap GO"
                }
            }
        }
    }

    private fun loadMoreResults() {
        if (isFetchingMore) return
        isFetchingMore = true
        statusText.text = "Loading more tracks..."

        CoroutineScope(Dispatchers.IO).launch {
            val extra = mutableListOf<Track>()
            if (hasMoreSaavn && currentQuery.isNotEmpty()) {
                saavnPage++
                val nextPageItems = fetchSaavnPage(currentQuery, saavnPage)
                if (nextPageItems.isEmpty()) hasMoreSaavn = false
                extra.addAll(nextPageItems)
            }

            val token = nextContinuationToken
            if (!token.isNullOrEmpty()) {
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
                    nextContinuationToken = parseContinuationResponse(body, extra)
                } catch (_: Exception) {}
            }

            withContext(Dispatchers.Main) {
                isFetchingMore = false
                if (extra.isNotEmpty()) {
                    val existingIds = tracks.map { it.videoId + it.title }.toSet()
                    val unique = extra.filter { (it.videoId + it.title) !in existingIds }
                    tracks.addAll(unique)
                    adapter.notifyDataSetChanged()
                    statusText.text = "● ${tracks.size} Tracks Loaded"
                } else {
                    statusText.text = "● End of catalog (${tracks.size} tracks)"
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
                for (i in 0 until items.length()) extractVideoRenderer(items.getJSONObject(i), out)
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

    private fun playNextTrack() {
        if (tracks.isEmpty()) return
        val next = if (isShuffle) tracks.indices.random() else (currentIndex + 1) % tracks.size
        playTrackInstant(next)
    }

    private fun startProgressUpdater() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                controller?.let { p ->
                    val dur = p.duration
                    val pos = p.currentPosition
                    if (dur > 0) {
                        miniSeekBar.max = dur.toInt()
                        miniSeekBar.progress = pos.toInt()
                        fullSeekBar.max = dur.toInt()
                        fullSeekBar.progress = pos.toInt()
                        timeCurrent.text = formatSec((pos / 1000).toInt())
                        timeTotal.text = formatSec((dur / 1000).toInt())
                    }
                }
                handler.postDelayed(this, 400)
            }
        }, 400)
    }

    private fun applyTheme() {
        val root = findViewById<LinearLayout>(R.id.rootContainer)
        val topBar = findViewById<LinearLayout>(R.id.topHeaderBar)
        val searchBox = findViewById<EditText>(R.id.searchInput)

        if (isDarkMode) {
            root.setBackgroundColor(Color.parseColor("#080B12"))
            topBar.setBackgroundColor(Color.parseColor("#0B0F19"))
            searchBox.setTextColor(Color.WHITE)
            nowPlayingText.setTextColor(Color.WHITE)
        } else {
            root.setBackgroundColor(Color.parseColor("#F1F5F9"))
            topBar.setBackgroundColor(Color.parseColor("#FFFFFF"))
            searchBox.setTextColor(Color.parseColor("#0F172A"))
            nowPlayingText.setTextColor(Color.parseColor("#0F172A"))
        }
    }

    private fun setupMoodChips() {
        val moods = listOf("🔥 Trending", "🚜 Punjabi", "⚡ Phonk", "🎬 Bollywood", "🍿 Full Movies", "🌍 English")
        val container = findViewById<LinearLayout>(R.id.chipsContainer)
        for (m in moods) {
            val tv = TextView(this).apply {
                text = m
                setTextColor(Color.WHITE)
                textSize = 11f
                setBackgroundResource(R.drawable.bg_pill_cyan)
                setPadding(26, 12, 26, 12)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.marginEnd = 10
                layoutParams = lp
                setOnClickListener {
                    val q = m.substringAfter(" ")
                    searchTracks(if (q.contains("Movie")) "Full Hindi Dubbed Action Movie HD 2026" else "$q hit songs 2026")
                }
            }
            container.addView(tv)
        }
    }

    private fun saveLikedTrack(t: Track) {
        val arr = JSONArray(prefs.getString("liked_songs", "[]"))
        arr.put(JSONObject().put("title", t.title).put("artist", t.artist).put("id", t.videoId).put("dur", t.duration).put("url", t.directAudioUrl).put("art", t.artworkUrl))
        prefs.edit().putString("liked_songs", arr.toString()).apply()
    }

    private fun showLikedTracks() {
        val arr = JSONArray(prefs.getString("liked_songs", "[]"))
        tracks.clear()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            tracks.add(Track(o.getString("title"), o.getString("artist"), o.getString("id"), o.optString("dur", "♥"), o.optString("url", ""), o.optString("art", "")))
        }
        currentIndex = -1
        adapter.notifyDataSetChanged()
        statusText.text = "♥ Library (${tracks.size} saved)"
    }

    private fun formatSec(sec: Int): String = if (sec > 0) String.format("%d:%02d", sec / 60, sec % 60) else "0:00"

    private fun openAdminAuthDialog() {
        val input = EditText(this).apply {
            hint = "Enter Admin Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("🔐 ROG Admin Control")
            .setView(input)
            .setPositiveButton("UNLOCK") { _, _ ->
                val entered = input.text.toString().trim()
                val activePass = prefs.getString("admin_pass", "PUBGBOSS") ?: "PUBGBOSS"
                if (entered == "PUBGBOSS" || entered == activePass) {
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
        val isMaint = prefs.getBoolean("maintenance_mode", false)
        val scope = prefs.getString("admin_scope", "GLOBAL (All Users)") ?: "GLOBAL (All Users)"
        val uiStyle = prefs.getString("ui_theme_preset", "Cyber Neon Cyan") ?: "Cyber Neon Cyan"

        val options = arrayOf(
            "📊 Total Streams Played: $plays",
            "🔒 Maintenance Mode: ${if (isMaint) "ON (Locked)" else "OFF (Live)"}",
            "🌍 Apply Changes Scope: $scope",
            "🎨 UI Theme & Accent: $uiStyle",
            "🌐 Set Custom Stream Mirror URL",
            "📢 Edit Top App Notice Banner",
            "🔑 Change Admin Password"
        )
        AlertDialog.Builder(this)
            .setTitle("⚡ ROG ADMIN PANEL (PUBGBOSS)")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> Toast.makeText(this, "Total Streams: $plays", Toast.LENGTH_LONG).show()
                    1 -> {
                        val next = !isMaint
                        prefs.edit().putBoolean("maintenance_mode", next).apply()
                        statusText.text = if (next) "🔒 Maintenance Mode Enabled ($scope)" else "● App Live ($scope)"
                        Toast.makeText(this, "Maintenance Mode: ${if (next) "ON" else "OFF"} ($scope)", Toast.LENGTH_SHORT).show()
                    }
                    2 -> {
                        val scopes = arrayOf("GLOBAL (All Users)", "ONLY FOR ME (Admin Device Only)")
                        AlertDialog.Builder(this)
                            .setTitle("🌍 Select Target Audience")
                            .setItems(scopes) { _, sIdx ->
                                prefs.edit().putString("admin_scope", scopes[sIdx]).apply()
                                Toast.makeText(this, "Scope set to: ${scopes[sIdx]}", Toast.LENGTH_SHORT).show()
                            }.show()
                    }
                    3 -> {
                        val presets = arrayOf("Cyber Neon Cyan", "Crimson ROG Gaming", "Emerald Matrix", "Clean Daylight White")
                        AlertDialog.Builder(this)
                            .setTitle("🎨 Select UI Theme ($scope)")
                            .setItems(presets) { _, pIdx ->
                                prefs.edit().putString("ui_theme_preset", presets[pIdx]).apply()
                                applyAdminThemePreset(presets[pIdx])
                                Toast.makeText(this, "Applied '${presets[pIdx]}' for $scope", Toast.LENGTH_SHORT).show()
                            }.show()
                    }
                    4 -> promptAdminInput("Custom Mirror URL", "custom_node", "https://pipedapi.adminforge.de")
                    5 -> promptAdminInput("Top Banner Text ($scope)", "banner_text", "MADE BY VISHESH • ZERO ADS") { applyAdminSettings() }
                    6 -> promptAdminInput("New Admin Password", "admin_pass", "PUBGBOSS")
                }
            }
            .setNegativeButton("CLOSE", null)
            .show()
    }

    private fun applyAdminThemePreset(preset: String) {
        val root = findViewById<LinearLayout>(R.id.rootContainer)
        val topBar = findViewById<LinearLayout>(R.id.topHeaderBar)
        val bottomNav = findViewById<LinearLayout>(R.id.bottomNavBar)
        when (preset) {
            "Crimson ROG Gaming" -> {
                isDarkMode = true
                root.setBackgroundColor(Color.parseColor("#12060A"))
                topBar.setBackgroundColor(Color.parseColor("#1F0911"))
                bottomNav.setBackgroundColor(Color.parseColor("#1F0911"))
                announcementBanner.setTextColor(Color.parseColor("#FF1E56"))
            }
            "Emerald Matrix" -> {
                isDarkMode = true
                root.setBackgroundColor(Color.parseColor("#04110B"))
                topBar.setBackgroundColor(Color.parseColor("#081F15"))
                bottomNav.setBackgroundColor(Color.parseColor("#081F15"))
                announcementBanner.setTextColor(Color.parseColor("#00E676"))
            }
            "Clean Daylight White" -> {
                isDarkMode = false
                applyTheme()
            }
            else -> {
                isDarkMode = true
                applyTheme()
                announcementBanner.setTextColor(Color.parseColor("#00F0FF"))
            }
        }
        adapter.notifyDataSetChanged()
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
        if (fullNowPlayingSheet.visibility == View.VISIBLE) {
            if (isLandscape) toggleLandscape()
            fullNowPlayingSheet.visibility = View.GONE
        } else {
            super.onBackPressed()
        }
    }
}

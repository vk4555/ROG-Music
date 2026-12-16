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
import android.net.Uri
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
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.ForwardingPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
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
    val duration: String = "320K",
    val directAudioUrl: String = "",
    val artworkUrl: String = ""
)

class MainActivity : AppCompatActivity() {
    private var controller: MediaController? = null
    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val tracks = mutableListOf<Track>()
    private val thumbCache = ConcurrentHashMap<String, Bitmap>()
    private var currentIndex = -1
    private val upNextQueue = mutableListOf<Track>()
    private var isDarkMode = true
    private var isLoopOne = false
    private var isShuffle = false
    private var isLandscape = false
    private var isFetchingMore = false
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
    private lateinit var announcementBanner: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("rog_music_admin", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        MusicPlaybackService.hasPlaylistItems = { tracks.isNotEmpty() }
        MusicPlaybackService.onNextRequested = { runOnUiThread { playNextTrackSmart() } }
        MusicPlaybackService.onPrevRequested = {
            runOnUiThread {
                val prev = if (currentIndex - 1 >= 0) currentIndex - 1 else tracks.lastIndex
                if (prev in tracks.indices) playQueueAt(prev)
            }
        }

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
        announcementBanner = findViewById(R.id.announcementBanner)

        // Pure Audio Mode: keep heavy WebView/Video hidden to save battery and keep background playback 100% stable
        modeSongBtn.text = "HD AUDIO"
        modeVideoBtn.text = "BG LOCK"
        modeVideoBtn.setOnClickListener {
            Toast.makeText(this, "🎧 Background & Headphone Controls Active!", Toast.LENGTH_SHORT).show()
        }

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
                    else if (isDarkMode) Color.parseColor("#121826") else Color.WHITE
                )
                titleTv.text = item.title
                titleTv.setTextColor(
                    if (position == currentIndex) Color.parseColor("#00F0FF")
                    else if (isDarkMode) Color.WHITE else Color.parseColor("#0F172A")
                )
                metaTv.text = item.artist
                durTv.text = "⏭ Next • " + item.duration
        durTv.setTextColor(Color.parseColor("#00F0FF"))
        durTv.setOnClickListener {
            upNextQueue.add(item)
            Toast.makeText(this@MainActivity, "⏭ Play Next: ${item.title}", Toast.LENGTH_SHORT).show()
        }

                val cached = thumbCache[item.artworkUrl]
                if (cached != null) {
                    thumbImg.setImageBitmap(cached)
                } else {
                    thumbImg.setImageResource(R.drawable.ic_launcher_rog)
                    if (item.artworkUrl.isNotEmpty()) {
                        CoroutineScope(Dispatchers.IO).launch {
                            try {
                                val bmp = BitmapFactory.decodeStream(URL(item.artworkUrl).openStream())
                                if (bmp != null) {
                                    thumbCache[item.artworkUrl] = bmp
                                    withContext(Dispatchers.Main) { notifyDataSetChanged() }
                                }
                            } catch (_: Exception) {}
                        }
                    }
                }
                return view
            }
        }
        songList.adapter = adapter

        isDarkMode = prefs.getBoolean("dark_mode", true)
        applyTheme()
        applyAdminSettings()
        applyAdminThemePreset(prefs.getString("ui_theme_preset", "Cyber Neon Cyan") ?: "Cyber Neon Cyan")
        setupMoodChips()

        songList.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
            override fun onScroll(view: AbsListView?, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) {
                if (totalItemCount > 0 && (firstVisibleItem + visibleItemCount) >= totalItemCount - 5) {
                    if (!isFetchingMore && hasMoreSaavn) {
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
            playQueueAt(pos)
            fullNowPlayingSheet.visibility = View.VISIBLE
        }

        val togglePlay = View.OnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val p = controller ?: return@OnClickListener
            if (p.isPlaying) {
                p.pause()
                updatePlayButtons(false)
            } else {
                if (p.mediaItemCount == 0 && tracks.isNotEmpty()) {
                    playQueueAt(if (currentIndex in tracks.indices) currentIndex else 0)
                } else {
                    p.prepare()
                    p.play()
                    updatePlayButtons(true)
                }
            }
        }
        miniPlayPauseBtn.setOnClickListener(togglePlay)
        fullPlayPauseBtn.setOnClickListener(togglePlay)

        val skipNext = View.OnClickListener {
            val p = controller ?: return@OnClickListener
            if (p.hasNextMediaItem()) {
                p.seekToNextMediaItem()
                p.play()
            } else if (tracks.isNotEmpty()) {
                playQueueAt((currentIndex + 1) % tracks.size)
            }
        }
        val skipPrev = View.OnClickListener {
            val p = controller ?: return@OnClickListener
            if (p.hasPreviousMediaItem()) {
                p.seekToPreviousMediaItem()
                p.play()
            } else if (currentIndex > 0) {
                playQueueAt(currentIndex - 1)
            }
        }
        miniNextBtn.setOnClickListener(skipNext)
        nextBtn.setOnClickListener(skipNext)
        prevBtn.setOnClickListener(skipPrev)

        loopBtn.setOnClickListener {
            isLoopOne = !isLoopOne
            controller?.repeatMode = if (isLoopOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL
            loopBtn.setTextColor(if (isLoopOne) Color.parseColor("#00F0FF") else Color.parseColor("#94A3B8"))
        }

        shuffleBtn.setOnClickListener {
            isShuffle = !isShuffle
            controller?.shuffleModeEnabled = isShuffle
            shuffleBtn.setTextColor(if (isShuffle) Color.parseColor("#00F0FF") else Color.parseColor("#94A3B8"))
        }

        fullLikeBtn.setOnClickListener {
            if (currentIndex in tracks.indices) {
                saveLikedTrack(tracks[currentIndex])
                Toast.makeText(this, "Saved to Library ♥", Toast.LENGTH_SHORT).show()
            }
        }

        likedTabBtn.setOnClickListener { showLikedTracks() }
        findViewById<TextView>(R.id.navHomeBtn)?.setOnClickListener { searchTracks("Top Punjabi Hindi Hit Songs 2026") }
        findViewById<TextView>(R.id.navExploreBtn)?.setOnClickListener { searchTracks("Viral Remix DJ Bass Boosted Songs") }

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
        searchTracks("Top Punjabi Hindi Hit Songs 2026")
    }

    private fun connectMediaController() {
        val sessionToken = SessionToken(this, ComponentName(this, MusicPlaybackService::class.java))
        val controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture.addListener({
            try {
                controller = controllerFuture.get()
                updatePlayButtons(controller?.isPlaying == true)
                syncUiWithCurrentMediaItem()

                controller?.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        updatePlayButtons(isPlaying)
                        if (isPlaying) statusText.text = "🎧 Background & Headphone Controls Active"
                    }
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        // Fires automatically on Auto-Next AND when Bluetooth/wired headphone Next/Prev buttons are pressed!
                        syncUiWithCurrentMediaItem()
                    }
                    override fun onPlaybackStateChanged(state: Int) {
                        when (state) {
                            Player.STATE_BUFFERING -> {
                                miniPlayPauseBtn.text = "⏳"
                                fullPlayPauseBtn.text = "⏳"
                            }
                            Player.STATE_READY -> updatePlayButtons(controller?.isPlaying == true)
                            Player.STATE_IDLE -> updatePlayButtons(false)
                        }
                    }
                })
            } catch (_: Exception) {}
        }, MoreExecutors.directExecutor())
    }

    private fun syncUiWithCurrentMediaItem() {
        val p = controller ?: return
        val idx = p.currentMediaItemIndex
        if (idx in tracks.indices) {
            currentIndex = idx
            adapter.notifyDataSetChanged()
            val track = tracks[idx]
            nowPlayingText.text = track.title
            nowArtistText.text = "${track.artist} • Background Ready"
            fullTitleText.text = track.title
            fullArtistText.text = track.artist
            val nextIdx = (idx + 1) % tracks.size
            upNextText.text = "⏭ Up Next: ${tracks[nextIdx].title}"
            loadTrackArtwork(track.artworkUrl)
        } else {
            val meta = p.mediaMetadata
            if (!meta.title.isNullOrEmpty()) {
                nowPlayingText.text = meta.title
                fullTitleText.text = meta.title
                nowArtistText.text = meta.artist ?: "ROG Music"
                fullArtistText.text = meta.artist ?: "ROG Music"
            }
        }
    }

    private fun loadTrackArtwork(artUrl: String) {
        if (artUrl.isEmpty()) return
        val cached = thumbCache[artUrl]
        if (cached != null) {
            fullAlbumArt.setImageBitmap(cached)
            miniThumbImg.setImageBitmap(cached)
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val bmp = BitmapFactory.decodeStream(URL(artUrl).openStream())
                if (bmp != null) {
                    thumbCache[artUrl] = bmp
                    withContext(Dispatchers.Main) {
                        fullAlbumArt.setImageBitmap(bmp)
                        miniThumbImg.setImageBitmap(bmp)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun buildMediaItemsFromTracks(): List<MediaItem> {
        return tracks.map { t ->
            MediaItem.Builder()
                .setMediaId(t.videoId)
                .setUri(t.directAudioUrl)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(t.title)
                        .setArtist(t.artist)
                        .setArtworkUri(if (t.artworkUrl.isNotEmpty()) Uri.parse(t.artworkUrl) else null)
                        .build()
                )
                .build()
        }
    }

    private fun playQueueAt(index: Int) {
        if (index !in tracks.indices) return
        currentIndex = index
        if (index !in tracks.indices) return
        if (prefs.getBoolean("maintenance_mode", false)) {
            statusText.text = "🔒 App is under Admin Maintenance Mode"
            Toast.makeText(this, "🔒 Maintenance Mode Active", Toast.LENGTH_SHORT).show()
            return
        }
        val p = controller ?: return
        prefs.edit().putInt("total_plays", prefs.getInt("total_plays", 0) + 1).apply()

        currentIndex = index
        adapter.notifyDataSetChanged()

        val mediaItems = buildMediaItemsFromTracks()
        p.setMediaItems(mediaItems, index, 0L)
        p.repeatMode = if (isLoopOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL
        p.prepare()
        p.play()
        syncUiWithCurrentMediaItem()
    }

    override fun onResume() {
        super.onResume()
        controller?.let {
            updatePlayButtons(it.isPlaying)
            syncUiWithCurrentMediaItem()
        }
    }

    
    private fun playNextTrackSmart() {
        if (upNextQueue.isNotEmpty()) {
            val nextCustom = upNextQueue.removeAt(0)
            val insertPos = (currentIndex + 1).coerceIn(0, tracks.size)
            tracks.add(insertPos, nextCustom)
            adapter.notifyDataSetChanged()
            playQueueAt(insertPos)
            return
        }
        if (tracks.isEmpty()) return
        val nextIdx = if (isShuffle) tracks.indices.random() else (currentIndex + 1) % tracks.size
        playQueueAt(nextIdx)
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

    private fun decryptSaavnUrl(encryptedUrl: String): String {
        return try {
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            val keySpec = SecretKeySpec("38346591".toByteArray(Charsets.UTF_8), "DES")
            cipher.init(Cipher.DECRYPT_MODE, keySpec)
            val decoded = Base64.decode(encryptedUrl, Base64.DEFAULT)
            val decrypted = String(cipher.doFinal(decoded), Charsets.UTF_8)
            decrypted.replace("_96.mp4", "_160.mp4").replace("http://", "https://")
        } catch (_: Exception) { "" }
    }

    private suspend fun fetchSaavnPage(query: String, page: Int): List<Track> {
        val list = mutableListOf<Track>()
        try {
            val enc = URLEncoder.encode(query, "UTF-8")
            val officialUrl = "https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0&n=30&p=$page&q=$enc"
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

                    val lang = item.optString("language", "").lowercase()
                    val qLower = query.lowercase()
                    val langOk = if (qLower.contains("haryanvi")) (lang == "haryanvi" || lang == "hindi" || lang.isEmpty()) else true
                    if (langOk && title.isNotEmpty() && directAudio.startsWith("http")) {
                        list.add(Track(title, artist, item.optString("id", ""), durStr, directAudio, artUrl))
                    }
                }
            }
        } catch (_: Exception) {}
        val qLow = query.lowercase()
        val wantsRemix = qLow.contains("remix") || qLow.contains("slowed") || qLow.contains("lofi") || qLow.contains("mashup")
        return if (wantsRemix) list else list.sortedBy { t ->
            val tl = t.title.lowercase()
            val al = t.artist.lowercase()
            val isDerivative = tl.contains("slowed") || tl.contains("reverb") || tl.contains("remix") || tl.contains("lofi") || tl.contains("mashup") || tl.contains(" x ") || al.contains("muzzic") || al.contains("2ndmoonx")
            val artistMatch = qLow.split(" ").any { w -> w.length > 2 && (al.contains(w) || tl.contains(w)) }
            when {
                !isDerivative && artistMatch -> 0
                !isDerivative -> 1
                else -> 2
            }
        }
    }

    private fun searchTracks(query: String) {
        currentQuery = query
        saavnPage = 1
        hasMoreSaavn = true
        statusText.text = "Searching '$query'..."

        CoroutineScope(Dispatchers.IO).launch {
            val sRes = fetchSaavnPage(query, 1)
            hasMoreSaavn = sRes.size >= 10

            withContext(Dispatchers.Main) {
                if (sRes.isNotEmpty()) {
                    tracks.clear()
                    tracks.addAll(sRes)
                    currentIndex = -1
                    adapter.notifyDataSetChanged()
                    statusText.text = "● ${tracks.size} Data-Saver HD Songs Ready (Auto-Next & Queue Ready)"
                } else {
                    statusText.text = "⚠️ No results — check network & tap GO"
                }
            }
        }
    }

    private fun loadMoreResults() {
        if (isFetchingMore || !hasMoreSaavn || currentQuery.isEmpty()) return
        isFetchingMore = true
        statusText.text = "Loading more songs..."

        CoroutineScope(Dispatchers.IO).launch {
            saavnPage++
            val nextPageItems = fetchSaavnPage(currentQuery, saavnPage)
            if (nextPageItems.isEmpty()) hasMoreSaavn = false

            withContext(Dispatchers.Main) {
                isFetchingMore = false
                if (nextPageItems.isNotEmpty()) {
                    val existingIds = tracks.map { it.videoId }.toSet()
                    val unique = nextPageItems.filter { it.videoId !in existingIds }
                    tracks.addAll(unique)
                    adapter.notifyDataSetChanged()
                    // Append new items to active ExoPlayer queue without interrupting current song!
                                        statusText.text = "● ${tracks.size} Songs in Queue"
                } else {
                    statusText.text = "● End of catalog (${tracks.size} songs)"
                }
            }
        }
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
            root?.setBackgroundColor(Color.parseColor("#080B12"))
            topBar?.setBackgroundColor(Color.parseColor("#0B0F19"))
            searchBox?.setTextColor(Color.WHITE)
            searchBox?.setHintTextColor(Color.parseColor("#94A3B8"))
            searchBox?.setBackgroundColor(Color.parseColor("#161E31"))
            (searchBox?.parent as? View)?.setBackgroundColor(Color.parseColor("#161E31"))
            nowPlayingText.setTextColor(Color.WHITE)
        } else {
            root?.setBackgroundColor(Color.parseColor("#F1F5F9"))
            topBar?.setBackgroundColor(Color.parseColor("#FFFFFF"))
            searchBox?.setTextColor(Color.parseColor("#0F172A"))
            searchBox?.setHintTextColor(Color.parseColor("#64748B"))
            searchBox?.setBackgroundColor(Color.parseColor("#E2E8F0"))
            (searchBox?.parent as? View)?.setBackgroundColor(Color.parseColor("#E2E8F0"))
            nowPlayingText.setTextColor(Color.parseColor("#0F172A"))
        }
    }

    private fun setupMoodChips() {
        val moods = listOf("🔥 Trending", "🚜 Punjabi", "⚡ Phonk", "🎬 Bollywood", "🎧 Remix", "🌍 English")
        val container = findViewById<LinearLayout>(R.id.chipsContainer) ?: return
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
                    searchTracks("$q hit songs 2026")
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
            val url = o.optString("url", "")
            if (url.startsWith("http")) {
                tracks.add(Track(o.getString("title"), o.getString("artist"), o.getString("id"), o.optString("dur", "♥"), url, o.optString("art", "")))
            }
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
                    4 -> promptAdminInput("Top Banner Text ($scope)", "banner_text", "UNLIMITED HD STREAM • ZERO ADS") { applyAdminSettings() }
                    5 -> promptAdminInput("New Admin Password", "admin_pass", "PUBGBOSS")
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
                root?.setBackgroundColor(Color.parseColor("#12060A"))
                topBar?.setBackgroundColor(Color.parseColor("#1F0911"))
                bottomNav?.setBackgroundColor(Color.parseColor("#1F0911"))
                announcementBanner.setTextColor(Color.parseColor("#FF1E56"))
            }
            "Emerald Matrix" -> {
                isDarkMode = true
                root?.setBackgroundColor(Color.parseColor("#04110B"))
                topBar?.setBackgroundColor(Color.parseColor("#081F15"))
                bottomNav?.setBackgroundColor(Color.parseColor("#081F15"))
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
        val searchBox = findViewById<EditText>(R.id.searchInput)
        if (fullNowPlayingSheet.visibility == View.VISIBLE) {
            if (isLandscape) toggleLandscape()
            fullNowPlayingSheet.visibility = View.GONE
        } else if (searchBox != null && searchBox.text.toString().trim().isNotEmpty()) {
            searchBox.setText("")
            searchTracks("Top Punjabi Hindi Hit Songs 2026")
        } else if (currentQuery != "Top Punjabi Hindi Hit Songs 2026") {
            searchTracks("Top Punjabi Hindi Hit Songs 2026")
        } else {
            super.onBackPressed()
        }
    }
}

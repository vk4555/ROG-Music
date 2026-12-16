const fs = require('fs');

// 1. Fix miniPlayPauseBtn width in activity_main.xml so "PAUSE" never wraps onto two lines
const xmlPath = process.env.HOME + '/ROG-Music/app/src/main/res/layout/activity_main.xml';
let xml = fs.readFileSync(xmlPath, 'utf8');
xml = xml.replace('android:layout_width="42dp"\n                    android:layout_height="36dp"', 'android:layout_width="54dp"\n                    android:layout_height="36dp"');
xml = xml.replace('android:textSize="15sp"', 'android:textSize="13sp"');

// Add clean WebView inside the Full Player media box for 100% working Videos & Full Movies
xml = xml.replace(
  '<androidx.media3.ui.PlayerView\n                android:id="@+id/nativePlayerView"\n                android:layout_width="match_parent"\n                android:layout_height="match_parent"\n                android:visibility="gone"\n                app:use_controller="false" />',
  `<androidx.media3.ui.PlayerView
                android:id="@+id/nativePlayerView"
                android:layout_width="match_parent"
                android:layout_height="match_parent"
                android:visibility="gone"
                app:use_controller="false" />
            <WebView
                android:id="@+id/videoWebPlayer"
                android:layout_width="match_parent"
                android:layout_height="match_parent"
                android:visibility="gone" />`
);
fs.writeFileSync(xmlPath, xml);

// 2. Fix MainActivity.kt: Request ID lock (stops old song from overwriting next song) + Working Video/Movie Player
const ktPath = process.env.HOME + '/ROG-Music/app/src/main/java/com/roghub/music/MainActivity.kt';
let kt = fs.readFileSync(ktPath, 'utf8');

if (!kt.includes('android.webkit.WebView')) {
  kt = kt.replace('import android.widget.*', 'import android.webkit.WebChromeClient\nimport android.webkit.WebSettings\nimport android.webkit.WebView\nimport android.webkit.WebViewClient\nimport android.widget.*');
}

kt = kt.replace(
  'private var currentIndex = -1',
  'private var currentIndex = -1\n    private var playRequestId = 0L\n    private var activeStreamJob: Job? = null\n    private lateinit var videoWebPlayer: WebView'
);

kt = kt.replace(
  'nativePlayerView = findViewById(R.id.nativePlayerView)',
  `nativePlayerView = findViewById(R.id.nativePlayerView)
        videoWebPlayer = findViewById(R.id.videoWebPlayer)
        videoWebPlayer.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        videoWebPlayer.webChromeClient = WebChromeClient()
        videoWebPlayer.webViewClient = WebViewClient()`
);

// Fix Player.Listener so button never gets stuck on buffering icon
const cleanListener = `            controller?.addListener(object : Player.Listener {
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
            })`;

kt = kt.replace(/controller\?\.addListener\(object : Player\.Listener \{[\s\S]*?\}\s*\}\)/, cleanListener);

// Fix SONG vs VIDEO mode buttons to properly switch between ExoPlayer Audio and HD Video/Movie WebView
const fixedModeSwitch = `        modeSongBtn.setOnClickListener {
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
        }`;

kt = kt.replace(/modeSongBtn\.setOnClickListener \{[\s\S]*?if \(currentIndex in tracks\.indices\) playTrackInstant\(currentIndex, resumePos = controller\?\.currentPosition \?: 0L\)\n        \}/, fixedModeSwitch);

// Fix togglePlay button so it works cleanly in BOTH Song mode and Video/Movie mode
const fixedTogglePlay = `        val togglePlay = View.OnClickListener { v ->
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
        }`;

kt = kt.replace(/val togglePlay = View\.OnClickListener \{[\s\S]*?fullPlayPauseBtn\.setOnClickListener\(togglePlay\)/, fixedTogglePlay + "\n        miniPlayPauseBtn.setOnClickListener(togglePlay)\n        fullPlayPauseBtn.setOnClickListener(togglePlay)");

// Fix playTrackInstant with Request ID lock + automatic Video/Movie HD playback
const fixedPlayInstant = `    private fun playTrackInstant(index: Int, resumePos: Long = 0L) {
        if (index !in tracks.indices) return
        val reqId = ++playRequestId
        activeStreamJob?.cancel()

        currentIndex = index
        adapter.notifyDataSetChanged()

        val track = tracks[index]
        nowPlayingText.text = track.title
        nowArtistText.text = "\${track.artist} • Loading..."
        fullTitleText.text = track.title
        fullArtistText.text = track.artist
        miniPlayPauseBtn.text = "⏳"
        fullPlayPauseBtn.text = "⏳"
        statusText.text = "⚡ Loading \${track.title}..."

        val nextIdx = (currentIndex + 1) % tracks.size
        upNextText.text = "⏭ Up Next: \${tracks[nextIdx].title}"

        val artUrl = track.artworkUrl.ifEmpty { "https://i.ytimg.com/vi/\${track.videoId}/hqdefault.jpg" }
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

        // If user is in VIDEO mode OR clicked a Full Movie (videoId is 11-char YouTube ID with no direct Saavn audio), play HD Video!
        val isMovieOrVideo = isVideoMode || (track.directAudioUrl.isEmpty() && track.title.lowercase().let { it.contains("movie") || it.contains("full hindi") || it.contains("dubbed") })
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
                src="https://www.youtube-nocookie.com/embed/\${track.videoId}?autoplay=1&controls=1&rel=0&modestbranding=1&playsinline=1"
                frameborder="0" allow="autoplay; encrypted-media; fullscreen" allowfullscreen>
              </iframe>
            </body>
            </html>
            """.trimIndent()
            videoWebPlayer.loadDataWithBaseURL("https://www.youtube-nocookie.com", html, "text/html", "UTF-8", null)
            updatePlayButtons(true)
            nowArtistText.text = "\${track.artist} • HD Video / Movie"
            statusText.text = "🎬 Watching HD Video / Movie"
            return
        }

        // Audio Mode: Ensure WebView is stopped so only zero-heat ExoPlayer runs
        videoWebPlayer.loadUrl("about:blank")
        videoWebPlayer.visibility = View.GONE
        nativePlayerView.visibility = View.GONE
        fullAlbumArt.visibility = View.VISIBLE

        if (track.directAudioUrl.isNotEmpty()) {
            startExoPlayerStream(track, track.directAudioUrl, resumePos)
            return
        }

        activeStreamJob = CoroutineScope(Dispatchers.IO).launch {
            val streamUrl = raceMirrorsForFastestStream(track, needVideo = false)
            if (!isActive || reqId != playRequestId) return@launch
            withContext(Dispatchers.Main) {
                if (reqId != playRequestId) return@withContext
                if (streamUrl.isNotEmpty()) {
                    startExoPlayerStream(track, streamUrl, resumePos)
                } else {
                    updatePlayButtons(false)
                    nowArtistText.text = "\${track.artist} • Tap VIDEO button above to watch"
                    statusText.text = "⚠️ Audio-only mirror busy — tap VIDEO tab above to watch"
                }
            }
        }
    }`;

kt = kt.replace(/private fun playTrackInstant\(index: Int, resumePos: Long = 0L\) \{[\s\S]*?private fun startExoPlayerStream/, fixedPlayInstant + "\n\n    private fun startExoPlayerStream");

fs.writeFileSync(ktPath, kt);
console.log("✅ Next-Song Race Bug, Play Button Glitch & Video/Movie Player Fixed!");

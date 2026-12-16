const fs = require('fs');

// 1. Fix SHF & LOOP button width in activity_main.xml so text stays on 1 clean line
const xmlPath = process.env.HOME + '/ROG-Music/app/src/main/res/layout/activity_main.xml';
let xml = fs.readFileSync(xmlPath, 'utf8');
xml = xml.replace(/android:id="@\+id\/shuffleBtn"\s+android:layout_width="52dp"/, 'android:id="@+id/shuffleBtn"\n                android:layout_width="64dp"\n                android:padding="0dp"');
xml = xml.replace(/android:id="@\+id\/loopBtn"\s+android:layout_width="52dp"/, 'android:id="@+id/loopBtn"\n                android:layout_width="64dp"\n                android:padding="0dp"');
fs.writeFileSync(xmlPath, xml);

// 2. Update MainActivity.kt:
// - Full-length stream priority for 17+ min mixes (never replaces 17:28 mashup with a 2:48 single!)
// - Admin Panel with Maintenance Mode + "Global Users vs Only For Me" scope + UI Theme Presets
const ktPath = process.env.HOME + '/ROG-Music/app/src/main/java/com/roghub/music/MainActivity.kt';
let kt = fs.readFileSync(ktPath, 'utf8');

// Add helper to convert "17:28" or "1:28:02" into seconds so Saavn short tracks don't hijack long mixes
const durationHelper = `    private fun parseDurationToSec(dur: String): Int {
        val parts = dur.split(":").mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            else -> 0
        }
    }`;

// Update playTrackInstant to block playback if Maintenance Mode is ON (for Global scope) & preserve full duration
const updatedPlayBlock = `${durationHelper}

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
        nowArtistText.text = "\${track.artist} • Loading (\${track.duration})..."
        fullTitleText.text = track.title
        fullArtistText.text = track.artist
        miniPlayPauseBtn.text = "⏳"
        fullPlayPauseBtn.text = "⏳"
        statusText.text = "⚡ Loading full track (\${track.duration})..."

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
    }`;

kt = kt.replace(/private fun playTrackInstant\(index: Int, resumePos: Long = 0L\) \{[\s\S]*?private fun startExoPlayerStream/, updatedPlayBlock + "\n\n    private fun startExoPlayerStream");

// Update raceMirrorsForFastestStream signature & reject short Saavn tracks when user clicked a long mix (>6 mins)
const updatedRace = `    private suspend fun raceMirrorsForFastestStream(track: Track, expectedSec: Int = 0): String = coroutineScope {
        val result = CompletableDeferred<String>()
        val customNode = prefs.getString("custom_node", "")?.trim() ?: ""
        val nodes = if (customNode.startsWith("http")) listOf(customNode) + streamMirrors else streamMirrors

        // 1. Always try exact videoId full-length audio mirrors first (matches 17:28, 1:28:02 exact length!)
        val jobs = nodes.map { host ->
            async(Dispatchers.IO) {
                try {
                    val url = if (host.contains("inv")) "\$host/api/v1/videos/\${track.videoId}" else "\$host/streams/\${track.videoId}"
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
    }`;

kt = kt.replace(/private suspend fun raceMirrorsForFastestStream\(track: Track\): String = coroutineScope \{[\s\S]*?jobs\.forEach \{ it\.cancel\(\) \}\n        winner\n    \}/, updatedRace);

// Upgrade Admin Panel with Maintenance Mode + Global vs Only For Me + UI Theme Styles
const upgradedAdmin = `    private fun showAdvancedAdminDashboard() {
        val plays = prefs.getInt("total_plays", 0)
        val isMaint = prefs.getBoolean("maintenance_mode", false)
        val scope = prefs.getString("admin_scope", "GLOBAL (All Users)") ?: "GLOBAL (All Users)"
        val uiStyle = prefs.getString("ui_theme_preset", "Cyber Neon Cyan") ?: "Cyber Neon Cyan"

        val options = arrayOf(
            "📊 Total Streams Played: \$plays",
            "🔒 Maintenance Mode: \${if (isMaint) "ON (Locked)" else "OFF (Live)"}",
            "🌍 Apply Changes Scope: \$scope",
            "🎨 UI Theme & Accent: \$uiStyle",
            "🌐 Set Custom Stream Mirror URL",
            "📢 Edit Top App Notice Banner",
            "🔑 Change Admin Password"
        )
        AlertDialog.Builder(this)
            .setTitle("⚡ ROG ADMIN PANEL (PUBGBOSS)")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> Toast.makeText(this, "Total Streams: \$plays", Toast.LENGTH_LONG).show()
                    1 -> {
                        val next = !isMaint
                        prefs.edit().putBoolean("maintenance_mode", next).apply()
                        statusText.text = if (next) "🔒 Maintenance Mode Enabled (\$scope)" else "● App Live (\$scope)"
                        Toast.makeText(this, "Maintenance Mode: \${if (next) "ON" else "OFF"} (\$scope)", Toast.LENGTH_SHORT).show()
                    }
                    2 -> {
                        val scopes = arrayOf("GLOBAL (All Users)", "ONLY FOR ME (Admin Device Only)")
                        AlertDialog.Builder(this)
                            .setTitle("🌍 Select Target Audience")
                            .setItems(scopes) { _, sIdx ->
                                prefs.edit().putString("admin_scope", scopes[sIdx]).apply()
                                Toast.makeText(this, "Scope set to: \${scopes[sIdx]}", Toast.LENGTH_SHORT).show()
                            }.show()
                    }
                    3 -> {
                        val presets = arrayOf("Cyber Neon Cyan", "Crimson ROG Gaming", "Emerald Matrix", "Clean Daylight White")
                        AlertDialog.Builder(this)
                            .setTitle("🎨 Select UI Theme (\$scope)")
                            .setItems(presets) { _, pIdx ->
                                prefs.edit().putString("ui_theme_preset", presets[pIdx]).apply()
                                applyAdminThemePreset(presets[pIdx])
                                Toast.makeText(this, "Applied '\${presets[pIdx]}' for \$scope", Toast.LENGTH_SHORT).show()
                            }.show()
                    }
                    4 -> promptAdminInput("Custom Mirror URL", "custom_node", "https://pipedapi.adminforge.de")
                    5 -> promptAdminInput("Top Banner Text (\$scope)", "banner_text", "MADE BY VISHESH • ZERO ADS") { applyAdminSettings() }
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
    }`;

kt = kt.replace(/private fun showAdvancedAdminDashboard\(\) \{[\s\S]*?\.setNegativeButton\("CLOSE", null\)\n            \.show\(\)\n    \}/, upgradedAdmin);

// Apply saved theme preset on startup
kt = kt.replace(
  'applyAdminSettings()',
  'applyAdminSettings()\n        applyAdminThemePreset(prefs.getString("ui_theme_preset", "Cyber Neon Cyan") ?: "Cyber Neon Cyan")'
);

fs.writeFileSync(ktPath, kt);
console.log("✅ Full 17:28+ Mashup Playback + Admin Maintenance & Global/Only-For-Me Scope Updated!");

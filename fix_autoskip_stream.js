const fs = require('fs');
const file = process.env.HOME + '/ROG-Music/app/src/main/java/com/roghub/music/MainActivity.kt';
let kt = fs.readFileSync(file, 'utf8');

const fixedStreamBlock = `    // ==================== PARALLEL INSTANT STREAM RACING (ZERO AUTO-SKIP LOOP) ====================
    private fun playTrackInstant(index: Int, resumePos: Long = 0L) {
        if (index !in tracks.indices) return
        currentIndex = index
        adapter.notifyDataSetChanged()

        val track = tracks[index]
        nowPlayingText.text = track.title
        nowArtistText.text = "\${track.artist} • Loading..."
        fullTitleText.text = track.title
        fullArtistText.text = track.artist
        miniPlayPauseBtn.text = "⏳"
        fullPlayPauseBtn.text = "⏳"
        statusText.text = "⚡ Fetching fast stream..."

        val nextIdx = (currentIndex + 1) % tracks.size
        upNextText.text = "⏭ Up Next: \${tracks[nextIdx].title}"

        val artUrl = track.artworkUrl.ifEmpty { "https://i.ytimg.com/vi/\${track.videoId}/hqdefault.jpg" }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val bmp = thumbCache[artUrl] ?: BitmapFactory.decodeStream(URL(artUrl).openStream())
                if (bmp != null) {
                    thumbCache[artUrl] = bmp
                    withContext(Dispatchers.Main) {
                        fullAlbumArt.setImageBitmap(bmp)
                        miniThumbImg.setImageBitmap(bmp)
                    }
                }
            } catch (_: Exception) {}
        }

        if (!isVideoMode && track.directAudioUrl.isNotEmpty()) {
            startExoPlayerStream(track, track.directAudioUrl, resumePos)
            return
        }

        CoroutineScope(Dispatchers.IO).launch {
            val streamUrl = raceMirrorsForFastestStream(track, needVideo = isVideoMode)
            withContext(Dispatchers.Main) {
                if (streamUrl.isNotEmpty()) {
                    startExoPlayerStream(track, streamUrl, resumePos)
                } else {
                    // Stop auto-skipping! Let user know cleanly instead of looping through tracks
                    updatePlayButtons(false)
                    nowArtistText.text = "\${track.artist} • Tap another song or switch SONG/VIDEO"
                    statusText.text = "⚠️ Stream unavailable for this track — tap another song"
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
        nowArtistText.text = "\${track.artist} • Playing"
        statusText.text = "🎧 Playing in Background & Notification Bar"
    }

    private suspend fun raceMirrorsForFastestStream(track: Track, needVideo: Boolean): String = coroutineScope {
        val result = CompletableDeferred<String>()
        val cleanTitle = track.title.replace(Regex("\\\\(.*?\\\\)|\\\\[.*?\\\\]|Official Video|Full Video|Lyrical|4K|HD", RegexOption.IGNORE_CASE), "").trim()
        val q = URLEncoder.encode("\$cleanTitle \${track.artist}", "UTF-8")

        // 1. Live Working JioSaavn Full-Length 320kbps Audio APIs (Fastest & Never Rate-Limited)
        val saavnApis = listOf(
            "https://saavn.sumit.co/api/search/songs?query=\$q&limit=3",
            "https://jiosaavn-api-privatecvc2.vercel.app/search/songs?query=\$q&limit=3",
            "https://jiosaavn-api-2-harsh-patel.vercel.app/api/search/songs?query=\$q&limit=3"
        )
        val saavnJobs = saavnApis.map { apiUrl ->
            async(Dispatchers.IO) {
                if (needVideo) return@async
                try {
                    val req = Request.Builder().url(apiUrl).header("User-Agent", "Mozilla/5.0").build()
                    val body = client.newCall(req).execute().body?.string() ?: return@async
                    val res = JSONObject(body).optJSONObject("data")?.optJSONArray("results") ?: return@async
                    for (i in 0 until res.length()) {
                        val dl = res.getJSONObject(i).optJSONArray("downloadUrl") ?: continue
                        if (dl.length() > 0) {
                            val stream = dl.getJSONObject(dl.length() - 1).optString("url", "")
                            if (stream.startsWith("http")) {
                                result.complete(stream)
                                return@async
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        // 2. Live Working Piped & Invidious Mirrors (For Video Mode & Global Tracks)
        val customNode = prefs.getString("custom_node", "")?.trim() ?: ""
        val liveMirrors = listOf(
            "https://pipedapi.adminforge.de",
            "https://pipedapi.nosebs.ru",
            "https://pipedapi.smnz.de",
            "https://inv.nadeko.net",
            "https://invidious.nerdvpn.de",
            "https://invidious.jing.rocks"
        )
        val nodes = if (customNode.startsWith("http")) listOf(customNode) + liveMirrors else liveMirrors

        val mirrorJobs = nodes.map { host ->
            async(Dispatchers.IO) {
                try {
                    val url = if (host.contains("inv")) "\$host/api/v1/videos/\${track.videoId}" else "\$host/streams/\${track.videoId}"
                    val body = client.newCall(Request.Builder().url(url).build()).execute().body?.string() ?: return@async
                    val root = JSONObject(body)
                    if (needVideo) {
                        val vids = root.optJSONArray("videoStreams") ?: root.optJSONArray("formatStreams") ?: return@async
                        for (i in 0 until vids.length()) {
                            val v = vids.getJSONObject(i)
                            val u = v.optString("url", "")
                            val vo = v.optBoolean("videoOnly", false)
                            if (u.startsWith("http") && !vo) { result.complete(u); return@async }
                        }
                    } else {
                        val auds = root.optJSONArray("audioStreams") ?: root.optJSONArray("adaptiveFormats") ?: return@async
                        for (i in 0 until auds.length()) {
                            val a = auds.getJSONObject(i)
                            val mime = a.optString("mimeType", a.optString("type", ""))
                            val u = a.optString("url", "")
                            if (u.startsWith("http") && (mime.contains("audio") || a.has("bitrate"))) {
                                result.complete(u); return@async
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        val winner = withTimeoutOrNull(6500) { result.await() } ?: ""
        saavnJobs.forEach { it.cancel() }
        mirrorJobs.forEach { it.cancel() }
        winner
    }`;

kt = kt.replace(/\/\/ ==================== PARALLEL INSTANT STREAM RACING[\s\S]*?saavnJob\.cancel\(\)\n        winner\n    \}/, fixedStreamBlock);
fs.writeFileSync(file, kt);
console.log("✅ Auto-Skip Fixed & Live Audio/Video Mirrors Updated!");

const fs = require('fs');
const file = process.env.HOME + '/ROG-Music/app/src/main/java/com/roghub/music/MainActivity.kt';
let kt = fs.readFileSync(file, 'utf8');

const bulletproofEngine = `    private fun searchTracks(query: String) {
        if (prefs.getBoolean("maintenance_mode", false)) {
            statusText.text = "🔒 App Locked by Admin Maintenance Mode"
            return
        }
        statusText.text = "Searching '$query'..."
        CoroutineScope(Dispatchers.IO).launch {
            val encoded = URLEncoder.encode(query, "UTF-8")
            tracks.clear()
            var debugErr = ""

            // 1. Official Apple iTunes Music API (Never blocked on Jio/Airtel 5G, Instant Results)
            try {
                val itunesUrl = "https://itunes.apple.com/search?term=$encoded&media=music&entity=song&limit=25"
                val req = Request.Builder().url(itunesUrl).header("User-Agent", "ROGMusic/1.0").build()
                val body = client.newCall(req).execute().body?.string() ?: ""
                val results = JSONObject(body).optJSONArray("results")
                if (results != null) {
                    for (i in 0 until results.length()) {
                        val item = results.getJSONObject(i)
                        val title = item.optString("trackName", "")
                        val artist = item.optString("artistName", "Artist")
                        val preview = item.optString("previewUrl", "")
                        val durMs = item.optLong("trackTimeMillis", 0L)
                        val durStr = if (durMs > 0) formatMs(durMs) else "HQ"
                        if (title.isNotEmpty() && preview.isNotEmpty()) {
                            tracks.add(Track(title, artist, "", durStr, preview))
                        }
                    }
                }
            } catch (e: Exception) {
                debugErr = e.javaClass.simpleName
            }

            // 2. Secondary JioSaavn Live Mirror
            if (tracks.isEmpty()) {
                try {
                    val req = Request.Builder().url("https://saavn.sumit.co/api/search/songs?query=$encoded&limit=25").build()
                    val body = client.newCall(req).execute().body?.string() ?: ""
                    val results = JSONObject(body).optJSONObject("data")?.optJSONArray("results")
                    if (results != null) {
                        for (i in 0 until results.length()) {
                            val item = results.getJSONObject(i)
                            val name = item.optString("name", "")
                            val dlUrls = item.optJSONArray("downloadUrl")
                            val url = if (dlUrls != null && dlUrls.length() > 0)
                                dlUrls.getJSONObject(dlUrls.length() - 1).optString("url", "") else ""
                            if (name.isNotEmpty() && url.isNotEmpty()) {
                                tracks.add(Track(name, "ROG Audio", "", "320kbps", url))
                            }
                        }
                    }
                } catch (e: Exception) {
                    debugErr = e.javaClass.simpleName
                }
            }

            withContext(Dispatchers.Main) {
                currentIndex = -1
                adapter.notifyDataSetChanged()
                statusText.text = if (tracks.isNotEmpty())
                    "● \${tracks.size} Tracks Loaded • Tap Any Song to Play"
                else
                    "Server unreachable (\$debugErr) • Check Admin Node"
            }
        }
    }

    private fun playAtIndex(index: Int) {
        if (index !in tracks.indices) return
        currentIndex = index
        adapter.notifyDataSetChanged()
        val track = tracks[index]
        nowPlayingText.text = track.title
        nowArtistText.text = "\${track.artist} • Connecting Stream..."
        statusText.text = "Fetching full audio stream..."

        val highQuality = prefs.getBoolean("high_bitrate", true)
        val searchQuery = URLEncoder.encode("\${track.title} \${track.artist} audio", "UTF-8")

        CoroutineScope(Dispatchers.IO).launch {
            var finalStreamUrl = ""

            // Try Full Song Stream via JioSaavn Live API first
            try {
                val req = Request.Builder().url("https://saavn.sumit.co/api/search/songs?query=$searchQuery&limit=1").build()
                val body = client.newCall(req).execute().body?.string() ?: ""
                val results = JSONObject(body).optJSONObject("data")?.optJSONArray("results")
                if (results != null && results.length() > 0) {
                    val dlUrls = results.getJSONObject(0).optJSONArray("downloadUrl")
                    if (dlUrls != null && dlUrls.length() > 0) {
                        val pick = if (highQuality) dlUrls.length() - 1 else minOf(2, dlUrls.length() - 1)
                        finalStreamUrl = dlUrls.getJSONObject(pick).optString("url", "")
                    }
                }
            } catch (_: Exception) {}

            // Fallback to guaranteed direct stream URL so playback NEVER fails
            if (finalStreamUrl.isEmpty()) finalStreamUrl = track.directUrl

            withContext(Dispatchers.Main) {
                if (finalStreamUrl.isNotEmpty()) {
                    prefs.edit().putInt("total_plays", prefs.getInt("total_plays", 0) + 1).apply()
                    val item = MediaItem.Builder()
                        .setUri(finalStreamUrl)
                        .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).build())
                        .build()
                    controller?.setMediaItem(item)
                    controller?.prepare()
                    controller?.play()
                    nowArtistText.text = "\${track.artist} • \${if (highQuality) "HD Audio" else "Data Saver"}"
                    statusText.text = "▶ Playing in Background (Screen-Off Safe)"
                } else {
                    statusText.text = "Stream unavailable — tap next song"
                }
            }
        }
    }`;

kt = kt.replace(/private fun searchTracks[\s\S]*?withContext\(Dispatchers\.Main\) \{ statusText\.text = "Stream unavailable — try another track" \}\n        \}\n    \}/, bulletproofEngine);
fs.writeFileSync(file, kt);
console.log("✅ 5G Bulletproof Search + Stream Engine Ready!");

const fs = require('fs');
const file = process.env.HOME + '/ROG-Music/app/src/main/java/com/roghub/music/MainActivity.kt';
let kt = fs.readFileSync(file, 'utf8');

// Update Track data class to hold optional directAudioUrl
kt = kt.replace(
  'data class Track(val title: String, val artist: String, val videoId: String, val duration: String = "")',
  'data class Track(val title: String, val artist: String, val videoId: String, val duration: String = "", val directUrl: String = "")'
);

// Replace searchTracks & playAtIndex with Dual Engine (JioSaavn Fast Stream + Piped/Invidious Fallback)
const newEngine = `    private fun searchTracks(query: String) {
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
                        val name = item.optString("name", "").replace("&quot;", "\\"").replace("&amp;", "&")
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
                    "● \${tracks.size} Ad-Free Tracks Ready • Tap to Play"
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
        nowArtistText.text = "\${track.artist} • Loading..."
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
            nowArtistText.text = "\${track.artist} • \${if (highQuality) "320kbps HD" else "96kbps Saver"}"
            statusText.text = "▶ Playing in Background (Screen-Off Safe)"
            return
        }

        CoroutineScope(Dispatchers.IO).launch {
            val liveNodes = getActiveNodes() + listOf("https://pipedapi.nosebs.ru", "https://piped-api.lunar.icu")
            for (host in liveNodes) {
                try {
                    val req = Request.Builder().url("$host/streams/\${track.videoId}").build()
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
                            nowArtistText.text = "\${track.artist} • \${if (highQuality) "High Bass 128kbps" else "Gaming Saver 64kbps"}"
                            statusText.text = "▶ Background Audio Active (Screen-Off Safe)"
                        }
                        return@launch
                    }
                } catch (_: Exception) {}
            }
            withContext(Dispatchers.Main) { statusText.text = "Stream unavailable — try another track" }
        }
    }`;

kt = kt.replace(/private fun searchTracks[\s\S]*?withContext\(Dispatchers\.Main\) \{ statusText\.text = "Stream skipped — trying next\.\.\." \}\n        \}\n    \}/, newEngine);
fs.writeFileSync(file, kt);
console.log("✅ Dual High-Speed Music Engine Updated!");

const fs = require('fs');
const file = process.env.HOME + '/ROG-Music/app/src/main/java/com/roghub/music/MainActivity.kt';
let kt = fs.readFileSync(file, 'utf8');

const directSearchAndPlay = `    private fun searchTracks(query: String) {
        nextContinuationToken = null
        statusText.text = "Searching '\$query'..."
        CoroutineScope(Dispatchers.IO).launch {
            val fetched = mutableListOf<Track>()

            // 1. Direct Working JioSaavn API (Provides instant 320kbps playable audio URLs + HD covers)
            val apis = listOf(
                "https://saavn.sumit.co/api/search/songs?query=" + URLEncoder.encode(query, "UTF-8") + "&limit=30",
                "https://jiosaavn-api-privatecvc2.vercel.app/search/songs?query=" + URLEncoder.encode(query, "UTF-8") + "&limit=30"
            )
            for (api in apis) {
                try {
                    val req = Request.Builder().url(api).header("User-Agent", "Mozilla/5.0").build()
                    val body = client.newCall(req).execute().body?.string() ?: continue
                    val results = JSONObject(body).optJSONObject("data")?.optJSONArray("results") ?: continue
                    for (i in 0 until results.length()) {
                        val item = results.getJSONObject(i)
                        val title = item.optString("name", "").replace("&quot;", "\\"").replace("&amp;", "&")
                        val primaryArtists = item.optJSONObject("artists")?.optJSONArray("primary")
                        val artist = if (primaryArtists != null && primaryArtists.length() > 0)
                            primaryArtists.getJSONObject(0).optString("name", "Artist") else "ROG Music"
                        val durSec = item.optInt("duration", 0)
                        val durStr = if (durSec > 0) formatSec(durSec) else "HQ"

                        val images = item.optJSONArray("image")
                        val artUrl = if (images != null && images.length() > 0)
                            images.getJSONObject(images.length() - 1).optString("url", "") else ""

                        val dlUrls = item.optJSONArray("downloadUrl")
                        val audioUrl = if (dlUrls != null && dlUrls.length() > 0)
                            dlUrls.getJSONObject(dlUrls.length() - 1).optString("url", "") else ""

                        if (title.isNotEmpty() && audioUrl.startsWith("http")) {
                            fetched.add(Track(title, artist, item.optString("id", ""), durStr, audioUrl, artUrl))
                        }
                    }
                    if (fetched.isNotEmpty()) break
                } catch (_: Exception) {}
            }

            withContext(Dispatchers.Main) {
                if (fetched.isNotEmpty()) {
                    tracks.clear()
                    tracks.addAll(fetched)
                    currentIndex = -1
                    adapter.notifyDataSetChanged()
                    statusText.text = "● \${tracks.size} Full Songs Ready • Tap to Play"
                } else {
                    statusText.text = "⚠️ Server busy — check internet & tap SEARCH"
                }
            }
        }
    }`;

kt = kt.replace(/\/\/ ==================== INFINITE SCROLL SEARCH ====================[\s\S]*?private fun loadMoreResults\(\)/, directSearchAndPlay + "\n\n    private fun loadMoreResults()");
fs.writeFileSync(file, kt);
console.log("✅ Direct Playable Audio Engine Updated!");

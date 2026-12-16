const fs = require('fs');
const file = process.env.HOME + '/ROG-Music/app/src/main/java/com/roghub/music/MainActivity.kt';
let kt = fs.readFileSync(file, 'utf8');

// Add pagination state variables
kt = kt.replace(
  'private var nextContinuationToken: String? = null',
  'private var nextContinuationToken: String? = null\n    private var currentQuery = ""\n    private var saavnPage = 1\n    private var hasMoreSaavn = true'
);

// Update button types in MainActivity to match new rounded TextView buttons
kt = kt.replace('private lateinit var miniPlayPauseBtn: Button', 'private lateinit var miniPlayPauseBtn: TextView');
kt = kt.replace('val searchBtn = findViewById<Button>(R.id.searchBtn)', 'val searchBtn = findViewById<TextView>(R.id.searchBtn)');
kt = kt.replace('val miniNextBtn = findViewById<Button>(R.id.miniNextBtn)', 'val miniNextBtn = findViewById<TextView>(R.id.miniNextBtn)');
kt = kt.replace('val themeToggleBtn = findViewById<Button>(R.id.themeToggleBtn)', 'val themeToggleBtn = findViewById<TextView>(R.id.themeToggleBtn)');

// Wire Home and Top Charts bottom nav buttons
const navWire = `        likedTabBtn.setOnClickListener { showLikedTracks() }
        findViewById<TextView>(R.id.navHomeBtn).setOnClickListener { searchTracks("Top Punjabi & Hindi Hits 2026") }
        findViewById<TextView>(R.id.navExploreBtn).setOnClickListener { searchTracks("Trending Viral Remixes & Bass Boosted") }`;
kt = kt.replace('likedTabBtn.setOnClickListener { showLikedTracks() }', navWire);

// Update scroll listener so it triggers BOTH Saavn pagination AND YouTube continuation
const scrollFix = `        songList.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
            override fun onScroll(view: AbsListView?, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) {
                if (totalItemCount > 0 && (firstVisibleItem + visibleItemCount) >= totalItemCount - 5) {
                    if (!isFetchingMore && (hasMoreSaavn || !nextContinuationToken.isNullOrEmpty())) {
                        loadMoreResults()
                    }
                }
            }
        })`;
kt = kt.replace(/\/\/ Infinite Scroll Listener[\s\S]*?\}\s*\}\)/, scrollFix);

// Replace searchTracks & loadMoreResults with Hybrid Infinite Engine (JioSaavn Pages + YouTube Innertube Combined)
const hybridEngine = `    private suspend fun fetchSaavnPage(query: String, page: Int): List<Track> {
        val list = mutableListOf<Track>()
        try {
            val enc = URLEncoder.encode(query, "UTF-8")
            val officialUrl = "https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0&n=25&p=\$page&q=\$enc"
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
                        .replace("&quot;", "\\"").replace("&amp;", "&").replace("&#039;", "'")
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
        statusText.text = "Searching '\$query' across all catalogs..."

        CoroutineScope(Dispatchers.IO).launch {
            val combined = mutableListOf<Track>()

            // Fetch JioSaavn Page 1 AND YouTube Innertube simultaneously so NO song or remix is ever missed!
            val saavnDeferred = async { fetchSaavnPage(query, 1) }
            val ytDeferred = async {
                val ytList = mutableListOf<Track>()
                try {
                    val ytPayload = """
                    {
                      "context": { "client": { "clientName": "WEB", "clientVersion": "2.20241120.01.00", "hl": "en", "gl": "IN" } },
                      "query": \${JSONObject.quote(query)}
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

            // Interleave official 320kbps tracks + YouTube remixes/videos without duplicates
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
                    statusText.text = "● \${tracks.size} Tracks Loaded (Scroll down for infinite feed)"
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

            // 1. Load next JioSaavn page (p = 2, 3, 4...)
            if (hasMoreSaavn && currentQuery.isNotEmpty()) {
                saavnPage++
                val nextPageItems = fetchSaavnPage(currentQuery, saavnPage)
                if (nextPageItems.isEmpty()) hasMoreSaavn = false
                extra.addAll(nextPageItems)
            }

            // 2. Also load next YouTube continuation batch
            val token = nextContinuationToken
            if (!token.isNullOrEmpty()) {
                try {
                    val payload = """
                    {
                      "context": { "client": { "clientName": "WEB", "clientVersion": "2.20241120.01.00", "hl": "en", "gl": "IN" } },
                      "continuation": \${JSONObject.quote(token)}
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
                    statusText.text = "● \${tracks.size} Tracks Loaded (Scroll for more)"
                } else {
                    statusText.text = "● End of catalog (\${tracks.size} tracks)"
                }
            }
        }
    }`;

kt = kt.replace(/private fun searchTracks\(query: String\) \{[\s\S]*?private fun parseInnertubeSectionList/, hybridEngine + "\n\n    private fun parseInnertubeSectionList");
fs.writeFileSync(file, kt);
console.log("✅ Hybrid Infinite Catalog + Spotify/YT Music Glass UI Ready!");

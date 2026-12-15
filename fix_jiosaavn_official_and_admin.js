const fs = require('fs');
const file = process.env.HOME + '/ROG-Music/app/src/main/java/com/roghub/music/MainActivity.kt';
let kt = fs.readFileSync(file, 'utf8');

// Add Cipher imports for official JioSaavn stream URL decryption
if (!kt.includes('javax.crypto.Cipher')) {
  kt = kt.replace(
    'import java.net.URL',
    'import android.util.Base64\nimport java.net.URL\nimport javax.crypto.Cipher\nimport javax.crypto.spec.SecretKeySpec'
  );
}

// 1. Set permanent Admin Password to PUBGBOSS
const permanentAdminAuth = `    private fun openAdminAuthDialog() {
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
    }`;

kt = kt.replace(/private fun openAdminAuthDialog\(\) \{[\s\S]*?\.show\(\)\n    \}/, permanentAdminAuth);

// 2. Replace searchTracks with Official JioSaavn Direct API + YouTube Innertube Fallback
const officialSearchBlock = `    private fun decryptSaavnUrl(encryptedUrl: String): String {
        return try {
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            val keySpec = SecretKeySpec("38346591".toByteArray(Charsets.UTF_8), "DES")
            cipher.init(Cipher.DECRYPT_MODE, keySpec)
            val decoded = Base64.decode(encryptedUrl, Base64.DEFAULT)
            val decrypted = String(cipher.doFinal(decoded), Charsets.UTF_8)
            decrypted.replace("_96.mp4", "_320.mp4").replace("http://", "https://")
        } catch (_: Exception) { "" }
    }

    private fun searchTracks(query: String) {
        nextContinuationToken = null
        statusText.text = "Searching '\$query'..."
        CoroutineScope(Dispatchers.IO).launch {
            val fetched = mutableListOf<Track>()

            // Engine 1: Official JioSaavn Direct API (Never down on Indian 5G networks, 320kbps HD audio)
            try {
                val enc = URLEncoder.encode(query, "UTF-8")
                val officialUrl = "https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0&n=30&p=1&q=\$enc"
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
                            fetched.add(Track(title, artist, item.optString("id", ""), durStr, directAudio, artUrl))
                        }
                    }
                }
            } catch (_: Exception) {}

            // Engine 2: YouTube Innertube Fallback (For Movies, Videos & Global Tracks)
            var contToken: String? = null
            if (fetched.isEmpty()) {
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
                    contToken = parseInnertubeSectionList(body, fetched)
                } catch (_: Exception) {}
            }

            withContext(Dispatchers.Main) {
                if (fetched.isNotEmpty()) {
                    tracks.clear()
                    tracks.addAll(fetched)
                    nextContinuationToken = contToken
                    currentIndex = -1
                    adapter.notifyDataSetChanged()
                    statusText.text = "● \${tracks.size} Full HD Songs Ready • Tap to Play"
                } else {
                    statusText.text = "⚠️ No results — check network & tap SEARCH"
                }
            }
        }
    }`;

kt = kt.replace(/private fun searchTracks\(query: String\) \{[\s\S]*?private fun loadMoreResults\(\)/, officialSearchBlock + "\n\n    private fun loadMoreResults()");
fs.writeFileSync(file, kt);
console.log("✅ Official JioSaavn Direct Engine + Permanent PUBGBOSS Admin Password Set!");

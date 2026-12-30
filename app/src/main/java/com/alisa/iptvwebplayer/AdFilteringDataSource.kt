package com.alisa.iptvwebplayer

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

class AdFilteringDataSource(private val upstream: DataSource) : DataSource {

    interface Listener {
        fun onAdRemoved(count: Int)
        fun onAdBlockStart()
        fun onAdBlockEnd()
        fun onAutoLearned(keyword: String)
    }

    var listener: Listener? = null
    var extraKeywords: List<String> = emptyList()
    var filteringEnabled: Boolean = true
    var autoLearn: Boolean = true

    private var servingFiltered = false
    private var filteredStream: InputStream? = null
    private var currentSpec: DataSpec? = null
    private var lastBlockActive = false

    private var majorityHost: String? = null
    private var hostCounts: Map<String, Int> = emptyMap()
    private var totalSegments = 0

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        currentSpec = dataSpec
        val url = dataSpec.uri.toString().lowercase()
        if (filteringEnabled && url.contains(".m3u8")) {
            val buffer = ByteArrayOutputStream()
            upstream.open(dataSpec)
            try {
                val chunk = ByteArray(8192)
                while (true) {
                    val read = upstream.read(chunk, 0, chunk.size)
                    if (read == -1) break
                    buffer.write(chunk, 0, read)
                }
            } finally {
                try {
                    upstream.close()
                } catch (e: Exception) {
                }
            }
            val text = String(buffer.toByteArray(), Charsets.UTF_8)
            val filtered = filterManifest(text, dataSpec.uri.toString())
            servingFiltered = true
            filteredStream = ByteArrayInputStream(filtered.toByteArray(Charsets.UTF_8))
            return filtered.length.toLong()
        }
        return upstream.open(dataSpec)
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        return if (servingFiltered) {
            val s = filteredStream ?: throw IOException("Filtered stream closed")
            s.read(target, offset, length)
        } else {
            upstream.read(target, offset, length)
        }
    }

    override fun getUri(): Uri? {
        return currentSpec?.uri ?: upstream.uri
    }

    override fun getResponseHeaders(): MutableMap<String, MutableList<String>> {
        return if (servingFiltered) HashMap() else upstream.responseHeaders
    }

    override fun close() {
        servingFiltered = false
        filteredStream = null
        try {
            upstream.close()
        } catch (e: Exception) {
        }
    }

    private fun filterManifest(text: String, baseUrl: String): String {
        var removed = 0
        var blockActive = false
        val learnedNow = LinkedHashSet<String>()

        computeHostStats(text, baseUrl)

        val lines = text.split("\n")
        val out = ArrayList<String>(lines.size)
        var pendingDiscontinuity: String? = null
        var dropNextDiscontinuity = false
        var inCueBlock = false
        var i = 0

        while (i < lines.size) {
            val raw = lines[i]
            val line = raw.trim()

            if (line.startsWith("#EXT-X-CUE-OUT")) {
                inCueBlock = true
                blockActive = true
                removed++
                i++
                continue
            }
            if (line.startsWith("#EXT-X-CUE-IN")) {
                inCueBlock = false
                blockActive = false
                i++
                continue
            }
            if (isCueTag(line)) {
                i++
                continue
            }
            if (line.isEmpty()) {
                out.add(raw)
                i++
                continue
            }
            if (line == "#EXT-X-DISCONTINUITY") {
                if (dropNextDiscontinuity) {
                    dropNextDiscontinuity = false
                } else {
                    pendingDiscontinuity = raw
                }
                i++
                continue
            }
            if (line.startsWith("#EXTINF")) {
                val skip = ArrayList<String>()
                var j = i + 1
                while (j < lines.size) {
                    val l2 = lines[j].trim()
                    if (l2.isEmpty()) {
                        j++
                        continue
                    }
                    if (l2.startsWith("#")) {
                        skip.add(lines[j])
                        j++
                        continue
                    }
                    break
                }
                val seg = if (j < lines.size) lines[j].trim() else ""
                if (seg.isNotEmpty()) {
                    var ad = isAdSegment(seg)
                    if (!ad && isAutoAd(seg, baseUrl)) {
                        ad = true
                        val h = hostOf(seg, baseUrl)
                        if (h != "relative") learnedNow.add(h)
                    }
                    if (ad) {
                        removed++
                        pendingDiscontinuity = null
                        dropNextDiscontinuity = true
                        i = j + 1
                        continue
                    }
                }
                if (pendingDiscontinuity != null) {
                    out.add(pendingDiscontinuity)
                    pendingDiscontinuity = null
                }
                out.add(raw)
                out.addAll(skip)
                i = j
                continue
            }
            if (!line.startsWith("#") && pendingDiscontinuity != null) {
                out.add(pendingDiscontinuity)
                pendingDiscontinuity = null
            }
            out.add(raw)
            i++
        }

        if (removed > 0) listener?.onAdRemoved(removed)
        if (blockActive != lastBlockActive) {
            lastBlockActive = blockActive
            if (blockActive) listener?.onAdBlockStart() else listener?.onAdBlockEnd()
        }
        for (h in learnedNow) listener?.onAutoLearned(h)
        return out.joinToString("\n")
    }

    private fun computeHostStats(text: String, baseUrl: String) {
        majorityHost = null
        totalSegments = 0
        if (!autoLearn) {
            hostCounts = emptyMap()
            return
        }
        val lines = text.split("\n")
        val counts = HashMap<String, Int>()
        var total = 0
        var i = 0
        while (i < lines.size) {
            if (lines[i].trim().startsWith("#EXTINF")) {
                var j = i + 1
                while (j < lines.size) {
                    val l2 = lines[j].trim()
                    if (l2.isEmpty() || l2.startsWith("#")) {
                        j++
                        continue
                    }
                    break
                }
                if (j < lines.size) {
                    val seg = lines[j].trim()
                    if (seg.isNotEmpty() && !seg.startsWith("#")) {
                        val h = hostOf(seg, baseUrl)
                        counts[h] = (counts[h] ?: 0) + 1
                        total++
                    }
                    i = j
                }
            }
            i++
        }
        hostCounts = counts
        totalSegments = total
        var best: String? = null
        var bestCount = 0
        for ((h, c) in counts) {
            if (c > bestCount) {
                best = h
                bestCount = c
            }
        }
        // Auto rule applies only when one host clearly dominates (> 50% of segments)
        if (best != null && total > 0 && bestCount * 1.0 / total > 0.5) {
            majorityHost = best
        }
    }

    private fun isAutoAd(seg: String, baseUrl: String): Boolean {
        if (!autoLearn) return false
        val majority = majorityHost ?: return false
        if (totalSegments < 5) return false
        val h = hostOf(seg, baseUrl)
        if (h == "relative" || h == majority) return false
        val share = (hostCounts[h] ?: 0) * 1.0 / totalSegments
        return share < 0.30
    }

    private fun hostOf(seg: String, baseUrl: String): String {
        return try {
            val base = if (baseUrl.contains("://")) baseUrl else "http://" + baseUrl
            val resolved = java.net.URI(base).resolve(seg.trim())
            val h = resolved.host
            if (h.isNullOrBlank()) "relative" else h.lowercase()
        } catch (e: Exception) {
            "relative"
        }
    }

    private fun isCueTag(line: String): Boolean {
        return line.startsWith("#EXT-X-CUE") ||
                line.startsWith("#EXT-X-SCTE35") ||
                line.startsWith("#EXT-X-BREAK") ||
                line.startsWith("#EXT-X-ASSET") ||
                (line.startsWith("#EXT-X-DATERANGE") && line.contains("SCTE35"))
    }

    private fun isAdSegment(uri: String): Boolean {
        val u = uri.lowercase()
        for (p in DEFAULT_PATTERNS) {
            if (u.contains(p)) return true
        }
        for (k in extraKeywords) {
            val kw = k.trim().lowercase()
            if (kw.isNotEmpty() && u.contains(kw)) return true
        }
        return false
    }

    companion object {
        private val DEFAULT_PATTERNS = listOf(
            "/ad/", "/ads/", "/advertising", "/advert/", "/preroll", "/midroll",
            "/postroll", "adfox", "adriver", "adform", "doubleclick", "pubads",
            "admob", "an.yandex.ru", "yandex.ru/clck", "vast.", "vmap", "bannerad"
        )
    }
}

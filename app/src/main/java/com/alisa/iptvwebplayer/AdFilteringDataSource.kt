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
    }

    var listener: Listener? = null
    var extraKeywords: List<String> = emptyList()
    var filteringEnabled: Boolean = true

    private var servingFiltered = false
    private var filteredStream: InputStream? = null
    private var currentSpec: DataSpec? = null
    private var lastBlockActive = false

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
            val filtered = filterManifest(text)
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

    private fun filterManifest(text: String): String {
        var removed = 0
        var blockActive = false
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
                if (seg.isNotEmpty() && isAdSegment(seg)) {
                    removed++
                    pendingDiscontinuity = null
                    dropNextDiscontinuity = true
                    i = j + 1
                } else {
                    if (pendingDiscontinuity != null) {
                        out.add(pendingDiscontinuity)
                        pendingDiscontinuity = null
                    }
                    out.add(raw)
                    out.addAll(skip)
                    i = j
                }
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
        return out.joinToString("\n")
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

package com.alisa.iptvwebplayer

object M3UParser {

    fun parse(text: String): List<Channel> {
        val result = mutableListOf<Channel>()
        var lastGroup = ""
        var pendingName: String? = null
        var pendingLogo = ""
        var pendingGroup = ""

        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val attrs = line.substringAfter(':', "")
                    val comma = lastCommaOutsideQuotes(attrs)
                    val name = if (comma in 0 until (attrs.length - 1)) {
                        attrs.substring(comma + 1).trim()
                    } else {
                        attrs.trim()
                    }
                    pendingName = name.ifEmpty { "Без названия" }
                    pendingLogo = attrValue(attrs, "tvg-logo")
                    pendingGroup = attrValue(attrs, "group-title").ifEmpty { lastGroup }
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    lastGroup = line.substringAfter(':').trim()
                    if (pendingName != null && pendingGroup.isEmpty()) {
                        pendingGroup = lastGroup
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val url = line
                    val isPage = !url.contains(".m3u8") && !url.contains(".ts") &&
                            url.startsWith("http")
                    if (pendingName != null) {
                        result.add(Channel(pendingName, url, pendingLogo, pendingGroup, isPage))
                        pendingName = null
                        pendingLogo = ""
                        pendingGroup = ""
                    } else {
                        result.add(Channel("Без названия", url, "", lastGroup, isPage))
                    }
                }
            }
        }
        return result
    }

    private fun lastCommaOutsideQuotes(s: String): Int {
        var inQuotes = false
        var last = -1
        for (i in s.indices) {
            when (s[i]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) last = i
            }
        }
        return last
    }

    private fun attrValue(s: String, attr: String): String {
        val pattern = attr + "=\"([^\"]*)\""
        return Regex(pattern).find(s)?.groupValues?.get(1) ?: ""
    }
}


package com.alisa.iptvwebplayer

object StreamCache {
    private val cache = mutableMapOf<String, ResolvedStream>()

    @Synchronized
    fun get(pageUrl: String): ResolvedStream? =
        cache[pageUrl]?.takeIf { !it.isExpired() }

    @Synchronized
    fun put(pageUrl: String, stream: ResolvedStream) { cache[pageUrl] = stream }

    @Synchronized
    fun invalidate(pageUrl: String) { cache.remove(pageUrl) }
}

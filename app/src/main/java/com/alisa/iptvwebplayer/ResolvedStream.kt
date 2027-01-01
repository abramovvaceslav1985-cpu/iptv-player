package com.alisa.iptvwebplayer

data class ResolvedStream(
    val url: String,
    val referer: String,
    val expiresAt: Long
) {
    fun isExpired() = System.currentTimeMillis() >= expiresAt
}

package com.alisa.iptvwebplayer

data class Channel(
    val name: String,
    val url: String,
    val logo: String = "",
    val group: String = "",
    val isPageUrl: Boolean = false
)

package com.marcorx6.library.data

data class Game(
    val name: String,
    val platform: String,
    val description: String,
    val url: String,
    val coverUrl: String = "",
    val coverLocalPath: String = "",
    val sourcePostUrl: String = "",
    val downloadLinks: String = "",
    val blogImported: Boolean = false,
    val platformManuallyCorrected: Boolean = false,
    val isFavorite: Boolean = false,
    val bloggerPostId: String = "",
    val bloggerHtml: String = "",
    val genre: String = "",
    val releaseYear: String = "",
    val packageSize: String = "",
    val version: String = "",
    val fileFormat: String = "",
    val language: String = "",
    val password: String = "",
    val rights: String = "",
    val bloggerLabels: List<String> = emptyList(),
    val linkUpdatedAt: Long = 0L
)

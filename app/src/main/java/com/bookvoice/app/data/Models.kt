package com.bookvoice.app.data

data class Chapter(
    val index: Int,
    val title: String,
    val content: String,
    val sentences: List<String> = emptyList()
)

data class Book(
    val id: String,
    val title: String,
    val format: String, // "TXT", "EPUB", "PDF"
    val totalChapters: Int,
    val lastChapterIndex: Int = 0,
    val lastSentenceIndex: Int = 0,
    val addedAt: Long = System.currentTimeMillis()
)

data class VoiceModel(
    val id: String,
    val name: String,
    val dirPath: String, // Absolute path or "asset:tts-model"
    val modelFileName: String,
    val tokensFileName: String = "tokens.txt",
    val lexiconFileName: String = "",
    val hasEspeakData: Boolean = false,
    val usePiperPhonemize: Boolean = false,
    val isBundledAsset: Boolean = false,
    val sampleRate: Int = 22050
)

enum class SleepTimerOption(val label: String, val minutes: Int) {
    OFF("Tắt", 0),
    MIN_15("15 phút", 15),
    MIN_30("30 phút", 30),
    MIN_45("45 phút", 45),
    MIN_60("60 phút", 60),
    END_OF_CHAPTER("Hết chương", -1)
}

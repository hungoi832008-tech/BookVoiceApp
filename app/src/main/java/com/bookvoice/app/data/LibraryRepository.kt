package com.bookvoice.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class LibraryRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("bookvoice_prefs", Context.MODE_PRIVATE)
    private val booksDir = File(context.filesDir, "books").apply { mkdirs() }
    val modelsDir = File(context.filesDir, "models").apply { mkdirs() }

    fun getBooks(): List<Book> {
        val jsonStr = prefs.getString("books_list", "[]") ?: "[]"
        val arr = JSONArray(jsonStr)
        val list = mutableListOf<Book>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            list.add(
                Book(
                    id = obj.getString("id"),
                    title = obj.getString("title"),
                    format = obj.getString("format"),
                    totalChapters = obj.getInt("totalChapters"),
                    lastChapterIndex = obj.optInt("lastChapterIndex", 0),
                    lastSentenceIndex = obj.optInt("lastSentenceIndex", 0),
                    addedAt = obj.optLong("addedAt", 0L)
                )
            )
        }
        return list.sortedByDescending { it.addedAt }
    }

    fun saveBook(title: String, format: String, chapters: List<Chapter>): Book {
        val id = UUID.randomUUID().toString().take(8)
        val bookDir = File(booksDir, id).apply { mkdirs() }

        val chaptersArr = JSONArray()
        for (ch in chapters) {
            val chObj = JSONObject().apply {
                put("index", ch.index)
                put("title", ch.title)
                put("content", ch.content)
                put("sentences", JSONArray(ch.sentences))
            }
            chaptersArr.put(chObj)
        }
        File(bookDir, "chapters.json").writeText(chaptersArr.toString(), Charsets.UTF_8)

        val book = Book(
            id = id,
            title = title,
            format = format,
            totalChapters = chapters.size
        )
        val updated = getBooks().toMutableList().apply { add(0, book) }
        persistBooks(updated)
        return book
    }

    fun loadChapters(bookId: String): List<Chapter> {
        val file = File(File(booksDir, bookId), "chapters.json")
        if (!file.exists()) return emptyList()
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        val list = mutableListOf<Chapter>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val sentArr = obj.getJSONArray("sentences")
            val sentences = List(sentArr.length()) { idx -> sentArr.getString(idx) }
            list.add(
                Chapter(
                    index = obj.getInt("index"),
                    title = obj.getString("title"),
                    content = obj.getString("content"),
                    sentences = sentences
                )
            )
        }
        return list
    }

    fun updateProgress(bookId: String, chapterIndex: Int, sentenceIndex: Int) {
        val updated = getBooks().map { book ->
            if (book.id == bookId) {
                book.copy(lastChapterIndex = chapterIndex, lastSentenceIndex = sentenceIndex)
            } else book
        }
        persistBooks(updated)
    }

    fun deleteBook(bookId: String) {
        File(booksDir, bookId).deleteRecursively()
        val updated = getBooks().filterNot { it.id == bookId }
        persistBooks(updated)
    }

    private fun persistBooks(books: List<Book>) {
        val arr = JSONArray()
        for (b in books) {
            arr.put(JSONObject().apply {
                put("id", b.id)
                put("title", b.title)
                put("format", b.format)
                put("totalChapters", b.totalChapters)
                put("lastChapterIndex", b.lastChapterIndex)
                put("lastSentenceIndex", b.lastSentenceIndex)
                put("addedAt", b.addedAt)
            })
        }
        prefs.edit().putString("books_list", arr.toString()).apply()
    }

    fun getVoiceModels(): List<VoiceModel> {
        val jsonStr = prefs.getString("voices_list", "[]") ?: "[]"
        val arr = JSONArray(jsonStr)
        val list = mutableListOf<VoiceModel>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            list.add(
                VoiceModel(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    dirPath = obj.getString("dirPath"),
                    modelFileName = obj.getString("modelFileName"),
                    tokensFileName = obj.optString("tokensFileName", "tokens.txt"),
                    lexiconFileName = obj.optString("lexiconFileName", ""),
                    hasEspeakData = obj.optBoolean("hasEspeakData", false),
                    usePiperPhonemize = obj.optBoolean("usePiperPhonemize", false),
                    isBundledAsset = obj.optBoolean("isBundledAsset", false),
                    sampleRate = obj.optInt("sampleRate", 22050)
                )
            )
        }
        return list
    }

    fun saveVoiceModel(voice: VoiceModel) {
        val updated = getVoiceModels().filterNot { it.id == voice.id }.toMutableList()
        updated.add(0, voice)
        persistVoices(updated)
    }

    fun deleteVoiceModel(voiceId: String) {
        val target = getVoiceModels().firstOrNull { it.id == voiceId }
        if (target != null && !target.isBundledAsset) {
            File(target.dirPath).deleteRecursively()
        }
        val updated = getVoiceModels().filterNot { it.id == voiceId }
        persistVoices(updated)
        if (getActiveVoiceId() == voiceId) {
            setActiveVoiceId(updated.firstOrNull()?.id ?: "")
        }
    }

    private fun persistVoices(voices: List<VoiceModel>) {
        val arr = JSONArray()
        for (v in voices) {
            arr.put(JSONObject().apply {
                put("id", v.id)
                put("name", v.name)
                put("dirPath", v.dirPath)
                put("modelFileName", v.modelFileName)
                put("tokensFileName", v.tokensFileName)
                put("lexiconFileName", v.lexiconFileName)
                put("hasEspeakData", v.hasEspeakData)
                put("usePiperPhonemize", v.usePiperPhonemize)
                put("isBundledAsset", v.isBundledAsset)
                put("sampleRate", v.sampleRate)
            })
        }
        prefs.edit().putString("voices_list", arr.toString()).apply()
    }

    fun getActiveVoiceId(): String = prefs.getString("active_voice_id", "") ?: ""
    fun setActiveVoiceId(id: String) = prefs.edit().putString("active_voice_id", id).apply()

    fun getSpeed(): Float = prefs.getFloat("tts_speed", 1.0f)
    fun setSpeed(speed: Float) = prefs.edit().putFloat("tts_speed", speed).apply()
}

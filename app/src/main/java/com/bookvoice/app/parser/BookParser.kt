package com.bookvoice.app.parser

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.bookvoice.app.data.Chapter
import com.bookvoice.app.tts.VietnameseTextNormalizer
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

data class ParsedBookResult(
    val title: String,
    val format: String,
    val chapters: List<Chapter>
)

object BookParser {

    fun getFileName(context: Context, uri: Uri): String {
        var name = "sach_moi"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                name = cursor.getString(idx) ?: name
            }
        }
        return name
    }

    fun parse(context: Context, uri: Uri): ParsedBookResult {
        val fileName = getFileName(context, uri)
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val baseTitle = fileName.substringBeforeLast('.', fileName)

        return context.contentResolver.openInputStream(uri)?.use { stream ->
            when (ext) {
                "epub" -> parseEpub(stream, baseTitle)
                "pdf" -> parsePdf(context, stream, baseTitle)
                else -> parseTxt(stream, baseTitle)
            }
        } ?: throw IllegalStateException("Không thể mở file sách")
    }

    fun parseTxt(inputStream: InputStream, defaultTitle: String): ParsedBookResult {
        val bytes = inputStream.readBytes()
        val text = decodeTextBytes(bytes)
        val chapters = splitPlainTextIntoChapters(text)
        return ParsedBookResult(
            title = defaultTitle,
            format = "TXT",
            chapters = chapters
        )
    }

    fun parsePdf(context: Context, inputStream: InputStream, defaultTitle: String): ParsedBookResult {
        PDFBoxResourceLoader.init(context.applicationContext)
        val chapters = mutableListOf<Chapter>()

        PDDocument.load(inputStream).use { doc ->
            val totalPages = doc.numberOfPages
            val stripper = PDFTextStripper()
            val pagesPerChapter = 8
            var chapterIdx = 0

            var startPage = 1
            while (startPage <= totalPages) {
                val endPage = minOf(startPage + pagesPerChapter - 1, totalPages)
                stripper.startPage = startPage
                stripper.endPage = endPage
                val pageText = stripper.getText(doc).trim()
                if (pageText.isNotEmpty()) {
                    val sentences = VietnameseTextNormalizer.splitSentences(pageText)
                    if (sentences.isNotEmpty()) {
                        val title = if (startPage == endPage) "Trang $startPage"
                        else "Trang $startPage - $endPage"
                        chapters.add(
                            Chapter(
                                index = chapterIdx++,
                                title = title,
                                content = pageText,
                                sentences = sentences
                            )
                        )
                    }
                }
                startPage = endPage + 1
            }
        }

        if (chapters.isEmpty()) {
            throw IllegalStateException("File PDF này không có văn bản (có thể là PDF dạng ảnh scan).")
        }

        return ParsedBookResult(
            title = defaultTitle,
            format = "PDF",
            chapters = chapters
        )
    }

    fun parseEpub(inputStream: InputStream, defaultTitle: String): ParsedBookResult {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entries[entry.name] = zis.readBytes()
                }
                entry = zis.nextEntry
            }
        }

        val containerXml = entries["META-INF/container.xml"]
            ?: throw IllegalStateException("File EPUB không hợp lệ (thiếu container.xml)")
        val opfPath = extractOpfPath(containerXml)
            ?: entries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }
            ?: throw IllegalStateException("Không tìm thấy file .opf trong EPUB")

        val opfDir = if (opfPath.contains('/')) opfPath.substringBeforeLast('/') + "/" else ""
        val opfBytes = entries[opfPath]
            ?: throw IllegalStateException("Không đọc được nội dung .opf")

        val opfData = parseOpf(opfBytes)
        val bookTitle = opfData.title.ifBlank { defaultTitle }
        val chapters = mutableListOf<Chapter>()
        var chapterIdx = 0

        for (idref in opfData.spineIds) {
            val href = opfData.manifest[idref] ?: continue
            val fullPath = normalizeZipPath(opfDir + href)
            val htmlBytes = entries[fullPath] ?: entries[href] ?: continue
            val html = htmlBytes.toString(Charsets.UTF_8)
            val extractedTitle = extractHtmlTitle(html)
            val plainText = stripHtmlToText(html)
            val sentences = VietnameseTextNormalizer.splitSentences(plainText)
            if (sentences.isNotEmpty()) {
                val chapterTitle = extractedTitle.ifBlank { "Chương ${chapterIdx + 1}" }
                chapters.add(
                    Chapter(
                        index = chapterIdx++,
                        title = chapterTitle,
                        content = plainText,
                        sentences = sentences
                    )
                )
            }
        }

        if (chapters.isEmpty()) {
            throw IllegalStateException("Không tìm thấy nội dung văn bản trong EPUB")
        }

        return ParsedBookResult(
            title = bookTitle,
            format = "EPUB",
            chapters = chapters
        )
    }

    private fun decodeTextBytes(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        return try {
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            String(bytes, Charset.forName("windows-1258"))
        }
    }

    private fun splitPlainTextIntoChapters(text: String): List<Chapter> {
        val chapterHeaderRegex = Regex(
            "^\\s*(Chương|CHƯƠNG|Phần|PHẦN|Hồi|HỒI|Chapter|CHAPTER)\\s+[\\dIVXLCDM]+.*$",
            RegexOption.MULTILINE
        )
        val matches = chapterHeaderRegex.findAll(text).toList()

        if (matches.size >= 2) {
            val chapters = mutableListOf<Chapter>()
            var idx = 0
            if (matches.first().range.first > 50) {
                val intro = text.substring(0, matches.first().range.first).trim()
                val sentences = VietnameseTextNormalizer.splitSentences(intro)
                if (sentences.isNotEmpty()) {
                    chapters.add(Chapter(idx++, "Mở đầu", intro, sentences))
                }
            }
            for (i in matches.indices) {
                val start = matches[i].range.first
                val end = if (i + 1 < matches.size) matches[i + 1].range.first else text.length
                val title = matches[i].value.trim().take(80)
                val body = text.substring(start, end).trim()
                val sentences = VietnameseTextNormalizer.splitSentences(body)
                if (sentences.isNotEmpty()) {
                    chapters.add(Chapter(idx++, title, body, sentences))
                }
            }
            if (chapters.isNotEmpty()) return chapters
        }

        // Fallback: split into ~6000-char sections at paragraph boundaries
        val chapters = mutableListOf<Chapter>()
        val paragraphs = text.split(Regex("\\n{2,}"))
        val buf = StringBuilder()
        var idx = 0

        for (p in paragraphs) {
            val trimmed = p.trim()
            if (trimmed.isEmpty()) continue
            if (buf.length + trimmed.length > 6000 && buf.isNotEmpty()) {
                val content = buf.toString().trim()
                val sentences = VietnameseTextNormalizer.splitSentences(content)
                if (sentences.isNotEmpty()) {
                    chapters.add(Chapter(idx++, "Phần ${idx}", content, sentences))
                }
                buf.clear()
            }
            if (buf.isNotEmpty()) buf.append("\n\n")
            buf.append(trimmed)
        }
        if (buf.isNotEmpty()) {
            val content = buf.toString().trim()
            val sentences = VietnameseTextNormalizer.splitSentences(content)
            if (sentences.isNotEmpty()) {
                chapters.add(Chapter(idx++, "Phần ${idx}", content, sentences))
            }
        }
        return chapters
    }

    private fun extractOpfPath(containerBytes: ByteArray): String? {
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(ByteArrayInputStream(containerBytes), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "rootfile") {
                val fullPath = parser.getAttributeValue(null, "full-path")
                if (!fullPath.isNullOrBlank()) return fullPath
            }
            event = parser.next()
        }
        return null
    }

    private data class OpfData(
        val title: String,
        val manifest: Map<String, String>,
        val spineIds: List<String>
    )

    private fun parseOpf(opfBytes: ByteArray): OpfData {
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newPullParser()
        parser.setInput(ByteArrayInputStream(opfBytes), "UTF-8")

        var title = ""
        val manifest = mutableMapOf<String, String>()
        val spineIds = mutableListOf<String>()
        var inTitle = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase()) {
                        "title" -> inTitle = true
                        "item" -> {
                            val id = parser.getAttributeValue(null, "id")
                            val href = parser.getAttributeValue(null, "href")
                            val mediaType = parser.getAttributeValue(null, "media-type") ?: ""
                            if (!id.isNullOrBlank() && !href.isNullOrBlank() &&
                                (mediaType.contains("html", ignoreCase = true) ||
                                    href.endsWith(".html", ignoreCase = true) ||
                                    href.endsWith(".xhtml", ignoreCase = true) ||
                                    href.endsWith(".htm", ignoreCase = true))
                            ) {
                                manifest[id] = java.net.URLDecoder.decode(href, "UTF-8")
                            }
                        }
                        "itemref" -> {
                            val idref = parser.getAttributeValue(null, "idref")
                            if (!idref.isNullOrBlank()) spineIds.add(idref)
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inTitle && title.isBlank()) {
                        title = parser.text?.trim() ?: ""
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("title", ignoreCase = true)) {
                        inTitle = false
                    }
                }
            }
            event = parser.next()
        }
        return OpfData(title, manifest, spineIds)
    }

    private fun extractHtmlTitle(html: String): String {
        val headingMatch = Regex("<h[1-3][^>]*>(.*?)</h[1-3]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)
        if (headingMatch != null) {
            val clean = stripHtmlToText(headingMatch.groupValues[1]).trim()
            if (clean.isNotBlank() && clean.length <= 100) return clean
        }
        val titleMatch = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)
        if (titleMatch != null) {
            val clean = stripHtmlToText(titleMatch.groupValues[1]).trim()
            if (clean.isNotBlank() && clean.length <= 100 && !clean.equals("unknown", ignoreCase = true)) {
                return clean
            }
        }
        return ""
    }

    private fun stripHtmlToText(html: String): String {
        var text = html
            .replace(Regex("<head[^>]*>.*?</head>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<(br|p|div|h[1-6]|li|tr)[^>]*>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")

        text = text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
            .replace("&hellip;", "...")

        return text.replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    private fun normalizeZipPath(path: String): String {
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        val stack = ArrayDeque<String>()
        for (p in parts) {
            if (p == ".." && stack.isNotEmpty()) stack.removeLast()
            else if (p != "..") stack.addLast(p)
        }
        return stack.joinToString("/")
    }
}

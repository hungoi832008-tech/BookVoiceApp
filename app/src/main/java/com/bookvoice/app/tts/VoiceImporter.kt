package com.bookvoice.app.tts

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.bookvoice.app.data.LibraryRepository
import com.bookvoice.app.data.VoiceModel
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream

object VoiceImporter {

    fun scanBundledAssetVoice(context: Context): VoiceModel? {
        return try {
            val files = context.assets.list("tts-model")?.toList() ?: return null
            val onnxFile = files.firstOrNull { it.endsWith(".onnx", ignoreCase = true) } ?: return null
            val tokensFile = files.firstOrNull { it == "tokens.txt" } ?: ""
            val lexiconFile = files.firstOrNull { it.contains("lexicon", ignoreCase = true) && it.endsWith(".txt") } ?: ""
            VoiceModel(
                id = "bundled_asset",
                name = "Giọng mặc định (${onnxFile.substringBeforeLast('.')})",
                dirPath = "tts-model",
                modelFileName = onnxFile,
                tokensFileName = tokensFile.ifEmpty { "tokens.txt" },
                lexiconFileName = lexiconFile,
                usePiperPhonemize = lexiconFile.isEmpty(),
                isBundledAsset = true
            )
        } catch (_: Exception) {
            null
        }
    }

    fun importFromUris(
        context: Context,
        repo: LibraryRepository,
        uris: List<Uri>,
        customName: String? = null
    ): VoiceModel {
        require(uris.isNotEmpty()) { "Vui lòng chọn ít nhất file .onnx (và tokens.txt hoặc .onnx.json)" }

        val voiceId = "voice_" + UUID.randomUUID().toString().take(8)
        val destDir = File(repo.modelsDir, voiceId).apply { mkdirs() }

        try {
            for (uri in uris) {
                val name = getFileName(context, uri)
                if (name.endsWith(".zip", ignoreCase = true)) {
                    extractZip(context, uri, destDir)
                } else {
                    val outFile = File(destDir, name)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        outFile.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }

            val allFiles = destDir.walkTopDown().filter { it.isFile }.toList()
            val onnxFile = allFiles.firstOrNull { it.name.endsWith(".onnx", ignoreCase = true) }
                ?: throw IllegalStateException("Không tìm thấy file model .onnx trong các file đã chọn")

            // Flatten into destDir if extracted inside a subfolder
            val modelDir = onnxFile.parentFile ?: destDir
            val tokensFile = File(modelDir, "tokens.txt")
            val jsonConfig = modelDir.listFiles()?.firstOrNull { it.name.endsWith(".onnx.json", ignoreCase = true) }

            if (!tokensFile.exists() && jsonConfig != null) {
                generateTokensTxtFromPiperJson(jsonConfig, tokensFile)
            }

            if (!tokensFile.exists()) {
                throw IllegalStateException("Thiếu file tokens.txt hoặc file cấu hình .onnx.json đi kèm model.")
            }

            val lexiconFile = modelDir.listFiles()?.firstOrNull {
                it.name.contains("lexicon", ignoreCase = true) && it.name.endsWith(".txt", ignoreCase = true)
            }

            val sampleRate = readSampleRateFromJson(jsonConfig) ?: 22050
            val voiceName = customName?.takeIf { it.isNotBlank() }
                ?: onnxFile.nameWithoutExtension.replace('_', ' ').replace('-', ' ')

            val model = VoiceModel(
                id = voiceId,
                name = voiceName,
                dirPath = modelDir.absolutePath,
                modelFileName = onnxFile.name,
                tokensFileName = tokensFile.name,
                lexiconFileName = lexiconFile?.name ?: "",
                usePiperPhonemize = lexiconFile == null,
                isBundledAsset = false,
                sampleRate = sampleRate
            )
            repo.saveVoiceModel(model)
            return model
        } catch (e: Exception) {
            destDir.deleteRecursively()
            throw e
        }
    }

    private fun extractZip(context: Context, uri: Uri, destDir: File) {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            ZipInputStream(BufferedInputStream(stream)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val outFile = File(destDir, entry.name).canonicalFile
                    if (outFile.path.startsWith(destDir.canonicalPath)) {
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            outFile.outputStream().use { zis.copyTo(it) }
                        }
                    }
                    entry = zis.nextEntry
                }
            }
        }
    }

    private fun generateTokensTxtFromPiperJson(jsonFile: File, tokensFile: File) {
        val root = JSONObject(jsonFile.readText(Charsets.UTF_8))
        val phonemeMap = root.optJSONObject("phoneme_id_map") ?: return
        val lines = mutableListOf<String>()
        val keys = phonemeMap.keys()
        while (keys.hasNext()) {
            val symbol = keys.next()
            val ids = phonemeMap.optJSONArray(symbol) ?: continue
            if (ids.length() > 0) {
                val id = ids.getInt(0)
                // Format expected by sherpa-onnx: "<symbol> <id>"
                lines.add("$symbol $id")
            }
        }
        tokensFile.writeText(lines.joinToString("\n") + "\n", Charsets.UTF_8)
    }

    private fun readSampleRateFromJson(jsonFile: File?): Int? {
        if (jsonFile == null || !jsonFile.exists()) return null
        return try {
            val root = JSONObject(jsonFile.readText(Charsets.UTF_8))
            root.optJSONObject("audio")?.optInt("sample_rate")?.takeIf { it > 0 }
        } catch (_: Exception) {
            null
        }
    }

    private fun getFileName(context: Context, uri: Uri): String {
        var name = "file_${System.currentTimeMillis()}"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                name = cursor.getString(idx) ?: name
            }
        }
        return name
    }
}

package com.bookvoice.app.tts

import android.content.Context
import android.util.Log
import com.bookvoice.app.data.VoiceModel
import com.github.csukuangfj.piper.phonemize.piperPhonemizeInitialize
import com.github.csukuangfj.piper.phonemize.piperPhonemizeText
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.getOfflineTtsConfig

object TtsManager {
    private const val TAG = "BookVoiceTts"

    @Volatile
    private var offlineTts: OfflineTts? = null

    @Volatile
    private var currentVoice: VoiceModel? = null

    @Volatile
    private var phonemizerInitialized = false

    private val lock = Any()

    fun isLoaded(): Boolean = offlineTts != null

    fun getLoadedVoice(): VoiceModel? = currentVoice

    fun loadVoice(context: Context, voice: VoiceModel) {
        synchronized(lock) {
            if (currentVoice?.id == voice.id && offlineTts != null) return

            offlineTts?.release()
            offlineTts = null
            currentVoice = null

            if (voice.usePiperPhonemize && !phonemizerInitialized) {
                piperPhonemizeInitialize(context.applicationContext)
                phonemizerInitialized = true
            }

            val config = getOfflineTtsConfig(
                modelDir = voice.dirPath,
                modelName = voice.modelFileName,
                lexicon = voice.lexiconFileName,
                numThreads = 2
            )

            val assetManager = if (voice.isBundledAsset) context.assets else null
            offlineTts = OfflineTts(assetManager = assetManager, config = config)
            currentVoice = voice
            Log.i(TAG, "Loaded TTS voice: ${voice.name}, sampleRate=${offlineTts?.sampleRate()}")
        }
    }

    fun synthesize(rawText: String, speed: Float = 1.0f, sid: Int = 0): GeneratedAudio? {
        val tts = offlineTts ?: return null
        val voice = currentVoice ?: return null
        val normalized = VietnameseTextNormalizer.normalizeForTts(rawText)
        if (normalized.isBlank()) return null

        return synchronized(lock) {
            val activeTts = offlineTts ?: return@synchronized null
            if (voice.usePiperPhonemize) {
                val lang = activeTts.lang().ifBlank { "vi" }
                val phonemizeResult = piperPhonemizeText(normalized, lang)
                if (phonemizeResult != null) {
                    try {
                        val codepoints = Array(phonemizeResult.numSentences) { i ->
                            phonemizeResult.getPhonemes(i)
                        }
                        val genConfig = GenerationConfig(
                            speed = speed,
                            sid = sid,
                            phonemeCodepoints = codepoints
                        )
                        return@synchronized activeTts.generateWithConfig(text = "", config = genConfig)
                    } finally {
                        phonemizeResult.close()
                    }
                }
            }
            activeTts.generate(text = normalized, sid = sid, speed = speed)
        }
    }

    fun release() {
        synchronized(lock) {
            offlineTts?.release()
            offlineTts = null
            currentVoice = null
        }
    }
}

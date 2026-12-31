package com.bookvoice.app.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.bookvoice.app.BookVoiceApplication
import com.bookvoice.app.MainActivity
import com.bookvoice.app.data.Book
import com.bookvoice.app.data.Chapter
import com.bookvoice.app.data.LibraryRepository
import com.bookvoice.app.data.SleepTimerOption
import com.bookvoice.app.tts.TtsManager
import com.k2fsa.sherpa.onnx.GeneratedAudio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlaybackUiState(
    val book: Book? = null,
    val chapters: List<Chapter> = emptyList(),
    val chapterIndex: Int = 0,
    val sentenceIndex: Int = 0,
    val isPlaying: Boolean = false,
    val isSynthesizing: Boolean = false,
    val speed: Float = 1.0f,
    val sleepTimer: SleepTimerOption = SleepTimerOption.OFF,
    val remainingSleepSeconds: Int = 0,
    val errorMessage: String? = null
)

object PlaybackController {
    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    internal fun update(transform: (PlaybackUiState) -> PlaybackUiState) {
        _state.value = transform(_state.value)
    }

    fun openBook(context: Context, repo: LibraryRepository, book: Book) {
        val chapters = repo.loadChapters(book.id)
        val safeChapter = book.lastChapterIndex.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
        val sentenceCount = chapters.getOrNull(safeChapter)?.sentences?.size ?: 0
        val safeSentence = book.lastSentenceIndex.coerceIn(0, (sentenceCount - 1).coerceAtLeast(0))

        _state.value = _state.value.copy(
            book = book,
            chapters = chapters,
            chapterIndex = safeChapter,
            sentenceIndex = safeSentence,
            speed = repo.getSpeed(),
            errorMessage = null
        )
    }

    fun play(context: Context) {
        val intent = Intent(context, AudioPlayerService::class.java).apply {
            action = AudioPlayerService.ACTION_PLAY
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun pause(context: Context) {
        context.startService(Intent(context, AudioPlayerService::class.java).apply {
            action = AudioPlayerService.ACTION_PAUSE
        })
    }

    fun nextSentence(context: Context) {
        context.startService(Intent(context, AudioPlayerService::class.java).apply {
            action = AudioPlayerService.ACTION_NEXT
        })
    }

    fun prevSentence(context: Context) {
        context.startService(Intent(context, AudioPlayerService::class.java).apply {
            action = AudioPlayerService.ACTION_PREV
        })
    }

    fun jumpTo(context: Context, chapterIdx: Int, sentenceIdx: Int, autoPlay: Boolean = true) {
        val st = _state.value
        val safeCh = chapterIdx.coerceIn(0, (st.chapters.size - 1).coerceAtLeast(0))
        val sentMax = (st.chapters.getOrNull(safeCh)?.sentences?.size ?: 1) - 1
        val safeSent = sentenceIdx.coerceIn(0, sentMax.coerceAtLeast(0))

        update { it.copy(chapterIndex = safeCh, sentenceIndex = safeSent) }
        st.book?.let { b ->
            LibraryRepository(context).updateProgress(b.id, safeCh, safeSent)
        }
        if (autoPlay || st.isPlaying) {
            play(context)
        }
    }

    fun setSpeed(context: Context, newSpeed: Float) {
        val clamped = newSpeed.coerceIn(0.6f, 2.2f)
        LibraryRepository(context).setSpeed(clamped)
        update { it.copy(speed = clamped) }
    }

    fun setSleepTimer(context: Context, option: SleepTimerOption) {
        val seconds = if (option.minutes > 0) option.minutes * 60 else 0
        update { it.copy(sleepTimer = option, remainingSleepSeconds = seconds) }
        if (option.minutes > 0) {
            context.startService(Intent(context, AudioPlayerService::class.java).apply {
                action = AudioPlayerService.ACTION_RESET_TIMER
            })
        }
    }
}

class AudioPlayerService : Service() {

    companion object {
        const val ACTION_PLAY = "com.bookvoice.app.PLAY"
        const val ACTION_PAUSE = "com.bookvoice.app.PAUSE"
        const val ACTION_NEXT = "com.bookvoice.app.NEXT"
        const val ACTION_PREV = "com.bookvoice.app.PREV"
        const val ACTION_STOP = "com.bookvoice.app.STOP"
        const val ACTION_RESET_TIMER = "com.bookvoice.app.RESET_TIMER"
        private const val NOTIFICATION_ID = 1001
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var playbackJob: Job? = null
    private var timerJob: Job? = null
    private var audioTrack: AudioTrack? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var repo: LibraryRepository

    override fun onCreate() {
        super.onCreate()
        repo = LibraryRepository(this)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BookVoice::PlaybackLock")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> startPlayback()
            ACTION_PAUSE -> pausePlayback()
            ACTION_NEXT -> moveRelative(1)
            ACTION_PREV -> moveRelative(-1)
            ACTION_RESET_TIMER -> startSleepTimerCountdown()
            ACTION_STOP -> {
                pausePlayback()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startPlayback() {
        val state = PlaybackController.state.value
        val book = state.book
        if (book == null || state.chapters.isEmpty()) {
            PlaybackController.update { it.copy(errorMessage = "Vui lòng chọn sách để nghe") }
            stopSelf()
            return
        }

        if (!TtsManager.isLoaded()) {
            val activeId = repo.getActiveVoiceId()
            val bundled = com.bookvoice.app.tts.VoiceImporter.scanBundledAssetVoice(this)
            val allVoices = if (bundled != null) listOf(bundled) + repo.getVoiceModels() else repo.getVoiceModels()
            val voice = allVoices.firstOrNull { it.id == activeId } ?: allVoices.firstOrNull()
            if (voice == null) {
                PlaybackController.update {
                    it.copy(errorMessage = "Chưa có giọng đọc offline. Hãy vào tab Giọng đọc để nạp file .onnx!")
                }
                stopSelf()
                return
            }
            try {
                TtsManager.loadVoice(this, voice)
            } catch (e: Exception) {
                PlaybackController.update {
                    it.copy(errorMessage = "Lỗi nạp giọng đọc: ${e.message}")
                }
                stopSelf()
                return
            }
        }

        startForeground(NOTIFICATION_ID, buildNotification(isPlaying = true))
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(4 * 60 * 60 * 1000L)
        }

        playbackJob?.cancel()
        PlaybackController.update { it.copy(isPlaying = true, errorMessage = null) }

        if (state.sleepTimer.minutes > 0 && timerJob == null) {
            startSleepTimerCountdown()
        }

        playbackJob = serviceScope.launch(Dispatchers.Default) {
            var chIdx = PlaybackController.state.value.chapterIndex
            var sentIdx = PlaybackController.state.value.sentenceIndex
            var prefetched: Pair<Pair<Int, Int>, Deferred<GeneratedAudio?>>? = null

            while (isActive) {
                val curState = PlaybackController.state.value
                val chapter = curState.chapters.getOrNull(chIdx) ?: break
                if (sentIdx >= chapter.sentences.size) {
                    if (curState.sleepTimer == SleepTimerOption.END_OF_CHAPTER) {
                        pausePlayback()
                        break
                    }
                    chIdx++
                    sentIdx = 0
                    if (chIdx >= curState.chapters.size) {
                        pausePlayback()
                        break
                    }
                    continue
                }

                PlaybackController.update {
                    it.copy(chapterIndex = chIdx, sentenceIndex = sentIdx, isSynthesizing = true)
                }
                curState.book?.let { repo.updateProgress(it.id, chIdx, sentIdx) }
                updateNotification(isPlaying = true)

                val speed = curState.speed
                val sentenceText = chapter.sentences[sentIdx]

                // Use prefetched audio if it matches (chIdx, sentIdx), otherwise synthesize now
                val audio: GeneratedAudio? = if (prefetched?.first == (chIdx to sentIdx)) {
                    prefetched.second.await()
                } else {
                    prefetched?.second?.cancel()
                    TtsManager.synthesize(sentenceText, speed = speed)
                }
                prefetched = null

                if (!isActive) break

                // Prefetch next sentence while playing current one
                val nextCoords = findNextSentence(curState.chapters, chIdx, sentIdx)
                if (nextCoords != null) {
                    val (nCh, nSent) = nextCoords
                    val nextText = curState.chapters[nCh].sentences[nSent]
                    val deferred = async(Dispatchers.Default) {
                        TtsManager.synthesize(nextText, speed = PlaybackController.state.value.speed)
                    }
                    prefetched = (nCh to nSent) to deferred
                }

                PlaybackController.update { it.copy(isSynthesizing = false) }

                if (audio != null && audio.samples.isNotEmpty()) {
                    playFloatSamples(audio.samples, audio.sampleRate)
                }

                if (!isActive) break
                sentIdx++
            }
        }
    }

    private fun findNextSentence(chapters: List<Chapter>, chIdx: Int, sentIdx: Int): Pair<Int, Int>? {
        val ch = chapters.getOrNull(chIdx) ?: return null
        return if (sentIdx + 1 < ch.sentences.size) {
            chIdx to (sentIdx + 1)
        } else if (chIdx + 1 < chapters.size && chapters[chIdx + 1].sentences.isNotEmpty()) {
            (chIdx + 1) to 0
        } else null
    }

    private fun playFloatSamples(samples: FloatArray, sampleRate: Int) {
        val track = ensureAudioTrack(sampleRate)
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
            track.play()
        }
        var offset = 0
        val chunkSize = 2048
        while (offset < samples.size && playbackJob?.isActive == true) {
            val count = minOf(chunkSize, samples.size - offset)
            val written = track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) break
            offset += written
        }
    }

    @Synchronized
    private fun ensureAudioTrack(sampleRate: Int): AudioTrack {
        val existing = audioTrack
        if (existing != null && existing.sampleRate == sampleRate && existing.state == AudioTrack.STATE_INITIALIZED) {
            return existing
        }
        existing?.release()

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(sampleRate / 2)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioTrack = track
        return track
    }

    private fun pausePlayback() {
        playbackJob?.cancel()
        playbackJob = null
        try {
            audioTrack?.pause()
            audioTrack?.flush()
        } catch (_: Exception) {
        }
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        PlaybackController.update { it.copy(isPlaying = false, isSynthesizing = false) }
        updateNotification(isPlaying = false)
    }

    private fun moveRelative(delta: Int) {
        val st = PlaybackController.state.value
        val curCh = st.chapters.getOrNull(st.chapterIndex) ?: return
        var newCh = st.chapterIndex
        var newSent = st.sentenceIndex + delta

        if (newSent < 0) {
            if (newCh > 0) {
                newCh--
                newSent = (st.chapters[newCh].sentences.size - 1).coerceAtLeast(0)
            } else {
                newSent = 0
            }
        } else if (newSent >= curCh.sentences.size) {
            if (newCh + 1 < st.chapters.size) {
                newCh++
                newSent = 0
            } else {
                newSent = curCh.sentences.size - 1
            }
        }

        PlaybackController.jumpTo(this, newCh, newSent, autoPlay = st.isPlaying)
    }

    private fun startSleepTimerCountdown() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive) {
                delay(1000L)
                val st = PlaybackController.state.value
                if (st.sleepTimer.minutes <= 0) break
                val next = st.remainingSleepSeconds - 1
                if (next <= 0) {
                    PlaybackController.update {
                        it.copy(sleepTimer = SleepTimerOption.OFF, remainingSleepSeconds = 0)
                    }
                    pausePlayback()
                    break
                } else {
                    PlaybackController.update { it.copy(remainingSleepSeconds = next) }
                }
            }
            timerJob = null
        }
    }

    private fun updateNotification(isPlaying: Boolean) {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(isPlaying))
    }

    private fun buildNotification(isPlaying: Boolean): Notification {
        val st = PlaybackController.state.value
        val bookTitle = st.book?.title ?: "BookVoice Offline"
        val chapterTitle = st.chapters.getOrNull(st.chapterIndex)?.title ?: ""

        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val prevPending = servicePendingIntent(ACTION_PREV, 1)
        val togglePending = servicePendingIntent(if (isPlaying) ACTION_PAUSE else ACTION_PLAY, 2)
        val nextPending = servicePendingIntent(ACTION_NEXT, 3)

        return NotificationCompat.Builder(this, BookVoiceApplication.PLAYBACK_CHANNEL_ID)
            .setContentTitle(bookTitle)
            .setContentText(chapterTitle)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .setOngoing(isPlaying)
            .addAction(android.R.drawable.ic_media_previous, "Trước", prevPending)
            .addAction(
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (isPlaying) "Tạm dừng" else "Phát",
                togglePending
            )
            .addAction(android.R.drawable.ic_media_next, "Tiếp", nextPending)
            .build()
    }

    private fun servicePendingIntent(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, AudioPlayerService::class.java).apply { this.action = action }
        return PendingIntent.getService(
            this, reqCode, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    override fun onDestroy() {
        playbackJob?.cancel()
        timerJob?.cancel()
        serviceScope.cancel()
        try {
            audioTrack?.release()
        } catch (_: Exception) {
        }
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

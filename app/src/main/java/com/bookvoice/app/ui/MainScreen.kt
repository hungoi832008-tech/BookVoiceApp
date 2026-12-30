package com.bookvoice.app.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bookvoice.app.data.Book
import com.bookvoice.app.data.LibraryRepository
import com.bookvoice.app.data.SleepTimerOption
import com.bookvoice.app.data.VoiceModel
import com.bookvoice.app.parser.BookParser
import com.bookvoice.app.service.PlaybackController
import com.bookvoice.app.tts.TtsManager
import com.bookvoice.app.tts.VoiceImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val context = LocalContext.current
    val repo = remember { LibraryRepository(context) }
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableIntStateOf(0) }
    var books by remember { mutableStateOf(repo.getBooks()) }
    var voices by remember { mutableStateOf(emptyList<VoiceModel>()) }
    var activeVoiceId by remember { mutableStateOf(repo.getActiveVoiceId()) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }

    val playbackState by PlaybackController.state.collectAsState()

    fun refreshVoices() {
        val bundled = VoiceImporter.scanBundledAssetVoice(context)
        val imported = repo.getVoiceModels()
        val combined = if (bundled != null) listOf(bundled) + imported else imported
        voices = combined
        if (activeVoiceId.isBlank() && combined.isNotEmpty()) {
            activeVoiceId = combined.first().id
            repo.setActiveVoiceId(activeVoiceId)
        }
    }

    LaunchedEffect(Unit) {
        refreshVoices()
        if (playbackState.book == null && books.isNotEmpty()) {
            PlaybackController.openBook(context, repo, books.first())
        }
    }

    val bookPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isBusy = true
                statusBanner = "Đang đọc và tách chương sách..."
                try {
                    val parsed = withContext(Dispatchers.IO) { BookParser.parse(context, uri) }
                    val saved = withContext(Dispatchers.IO) {
                        repo.saveBook(parsed.title, parsed.format, parsed.chapters)
                    }
                    books = repo.getBooks()
                    PlaybackController.openBook(context, repo, saved)
                    selectedTab = 1
                    statusBanner = "Đã thêm: ${saved.title} (${saved.totalChapters} chương)"
                } catch (e: Exception) {
                    statusBanner = "Lỗi mở sách: ${e.message}"
                } finally {
                    isBusy = false
                }
            }
        }
    }

    val voicePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                isBusy = true
                statusBanner = "Đang nạp model giọng đọc .onnx..."
                try {
                    val imported = withContext(Dispatchers.IO) {
                        VoiceImporter.importFromUris(context, repo, uris)
                    }
                    refreshVoices()
                    withContext(Dispatchers.IO) { TtsManager.loadVoice(context, imported) }
                    repo.setActiveVoiceId(imported.id)
                    activeVoiceId = imported.id
                    statusBanner = "Đã nạp giọng: ${imported.name}"
                } catch (e: Exception) {
                    statusBanner = "Lỗi nạp giọng: ${e.message}"
                } finally {
                    isBusy = false
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when (selectedTab) {
                            0 -> "Thư viện sách"
                            1 -> playbackState.book?.title ?: "Nghe sách"
                            else -> "Giọng đọc Offline"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.LibraryBooks, contentDescription = null) },
                    label = { Text("Thư viện") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Headphones, contentDescription = null) },
                    label = { Text("Nghe sách") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.RecordVoiceOver, contentDescription = null) },
                    label = { Text("Giọng đọc") }
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (statusBanner != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = statusBanner!!,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { statusBanner = null },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Đóng", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            when (selectedTab) {
                0 -> LibraryTab(
                    books = books,
                    onAddBook = {
                        bookPickerLauncher.launch(
                            arrayOf("text/plain", "application/epub+zip", "application/pdf", "*/*")
                        )
                    },
                    onOpenBook = { book ->
                        PlaybackController.openBook(context, repo, book)
                        selectedTab = 1
                    },
                    onDeleteBook = { book ->
                        repo.deleteBook(book.id)
                        books = repo.getBooks()
                    }
                )

                1 -> PlayerTab(
                    onGoToVoices = { selectedTab = 2 }
                )

                2 -> VoicesTab(
                    voices = voices,
                    activeVoiceId = activeVoiceId,
                    onImportVoice = {
                        voicePickerLauncher.launch(arrayOf("*/*"))
                    },
                    onSelectVoice = { voice ->
                        scope.launch {
                            isBusy = true
                            statusBanner = "Đang khởi tạo giọng ${voice.name}..."
                            try {
                                withContext(Dispatchers.IO) { TtsManager.loadVoice(context, voice) }
                                repo.setActiveVoiceId(voice.id)
                                activeVoiceId = voice.id
                                statusBanner = "Đang dùng giọng: ${voice.name}"
                            } catch (e: Exception) {
                                statusBanner = "Lỗi nạp giọng: ${e.message}"
                            } finally {
                                isBusy = false
                            }
                        }
                    },
                    onTestVoice = { voice ->
                        scope.launch {
                            isBusy = true
                            try {
                                withContext(Dispatchers.IO) {
                                    TtsManager.loadVoice(context, voice)
                                    val audio = TtsManager.synthesize(
                                        "Xin chào, đây là giọng đọc sách ngoại tuyến chạy trên điện thoại.",
                                        speed = playbackState.speed
                                    )
                                    if (audio != null && audio.samples.isNotEmpty()) {
                                        playPreviewAudio(audio.samples, audio.sampleRate)
                                    }
                                }
                                repo.setActiveVoiceId(voice.id)
                                activeVoiceId = voice.id
                            } catch (e: Exception) {
                                statusBanner = "Lỗi đọc thử: ${e.message}"
                            } finally {
                                isBusy = false
                            }
                        }
                    },
                    onDeleteVoice = { voice ->
                        if (TtsManager.getLoadedVoice()?.id == voice.id) {
                            TtsManager.release()
                        }
                        repo.deleteVoiceModel(voice.id)
                        refreshVoices()
                        activeVoiceId = repo.getActiveVoiceId()
                    }
                )
            }
        }
    }
}

@Composable
private fun LibraryTab(
    books: List<Book>,
    onAddBook: () -> Unit,
    onOpenBook: (Book) -> Unit,
    onDeleteBook: (Book) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Button(
            onClick = onAddBook,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Thêm sách (.txt, .epub, .pdf)")
        }

        Spacer(Modifier.height(16.dp))

        if (books.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.MenuBook,
                        contentDescription = null,
                        modifier = Modifier.size(64.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Chưa có sách nào.\nBấm nút phía trên để mở file sách từ máy.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(books) { _, book ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenBook(book) },
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = book.format,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = book.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Đang ở chương ${book.lastChapterIndex + 1}/${book.totalChapters}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onDeleteBook(book) }) {
                                Icon(
                                    Icons.Default.DeleteOutline,
                                    contentDescription = "Xóa sách",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerTab(onGoToVoices: () -> Unit) {
    val context = LocalContext.current
    val state by PlaybackController.state.collectAsState()
    var showChapterDialog by remember { mutableStateOf(false) }
    var showTimerDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val currentChapter = state.chapters.getOrNull(state.chapterIndex)

    LaunchedEffect(state.chapterIndex, state.sentenceIndex) {
        if (currentChapter != null && state.sentenceIndex in currentChapter.sentences.indices) {
            listState.animateScrollToItem((state.sentenceIndex - 1).coerceAtLeast(0))
        }
    }

    if (state.book == null || currentChapter == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "Hãy chọn một cuốn sách trong Thư viện để bắt đầu nghe.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Chapter bar
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showChapterDialog = true }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.List, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${currentChapter.title} (${state.chapterIndex + 1}/${state.chapters.size})",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Đổi chương",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (state.errorMessage != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.errorMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onGoToVoices) {
                        Text("Chọn giọng")
                    }
                }
            }
        }

        // Sentences reader area
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(currentChapter.sentences) { idx, sentence ->
                val isCurrent = idx == state.sentenceIndex
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.background,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            PlaybackController.jumpTo(context, state.chapterIndex, idx, autoPlay = true)
                        }
                ) {
                    Text(
                        text = sentence,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                        color = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onBackground
                    )
                }
            }
        }

        // Audio controls
        Surface(
            tonalElevation = 4.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = String.format(Locale.US, "Tốc độ: %.2fx", state.speed),
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = state.speed,
                        onValueChange = { PlaybackController.setSpeed(context, it) },
                        valueRange = 0.7f..2.0f,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp)
                    )
                    FilterChip(
                        selected = state.sleepTimer != SleepTimerOption.OFF,
                        onClick = { showTimerDialog = true },
                        leadingIcon = {
                            Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = {
                            val label = if (state.sleepTimer.minutes > 0 && state.remainingSleepSeconds > 0) {
                                "${state.remainingSleepSeconds / 60}p"
                            } else state.sleepTimer.label
                            Text(label)
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { PlaybackController.prevSentence(context) }) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Câu trước", modifier = Modifier.size(32.dp))
                    }

                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable {
                                if (state.isPlaying) PlaybackController.pause(context)
                                else PlaybackController.play(context)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (state.isSynthesizing && !state.isPlaying) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp
                            )
                        } else {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (state.isPlaying) "Tạm dừng" else "Phát",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }

                    IconButton(onClick = { PlaybackController.nextSentence(context) }) {
                        Icon(Icons.Default.SkipNext, contentDescription = "Câu tiếp", modifier = Modifier.size(32.dp))
                    }
                }
            }
        }
    }

    if (showChapterDialog) {
        AlertDialog(
            onDismissRequest = { showChapterDialog = false },
            title = { Text("Chọn chương") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    itemsIndexed(state.chapters) { idx, ch ->
                        ListItem(
                            headlineContent = { Text(ch.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingContent = {
                                if (idx == state.chapterIndex) {
                                    Icon(Icons.Default.Check, contentDescription = null)
                                }
                            },
                            modifier = Modifier.clickable {
                                showChapterDialog = false
                                PlaybackController.jumpTo(context, idx, 0, autoPlay = state.isPlaying)
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showChapterDialog = false }) { Text("Đóng") }
            }
        )
    }

    if (showTimerDialog) {
        AlertDialog(
            onDismissRequest = { showTimerDialog = false },
            title = { Text("Hẹn giờ tắt") },
            text = {
                Column {
                    SleepTimerOption.entries.forEach { opt ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    PlaybackController.setSleepTimer(context, opt)
                                    showTimerDialog = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = state.sleepTimer == opt,
                                onClick = {
                                    PlaybackController.setSleepTimer(context, opt)
                                    showTimerDialog = false
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(opt.label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTimerDialog = false }) { Text("Đóng") }
            }
        )
    }
}

@Composable
private fun VoicesTab(
    voices: List<VoiceModel>,
    activeVoiceId: String,
    onImportVoice: () -> Unit,
    onSelectVoice: (VoiceModel) -> Unit,
    onTestVoice: (VoiceModel) -> Unit,
    onDeleteVoice: (VoiceModel) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("Nạp giọng đọc Offline (.onnx)", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Chọn cùng lúc file .onnx và file .onnx.json (hoặc tokens.txt), hoặc chọn 1 file .zip chứa bộ model Piper / Sherpa-ONNX.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onImportVoice,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Chọn file model từ máy")
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        if (voices.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Chưa có model giọng đọc nào.\nHãy bấm nút trên để nạp file .onnx từ điện thoại.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(voices) { _, voice ->
                    val isSelected = voice.id == activeVoiceId
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectVoice(voice) },
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surface
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = { onSelectVoice(voice) }
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(voice.name, fontWeight = FontWeight.Medium)
                                Text(
                                    text = if (voice.isBundledAsset) "Đóng gói sẵn trong APK" else voice.modelFileName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onTestVoice(voice) }) {
                                Icon(Icons.Default.VolumeUp, contentDescription = "Nghe thử")
                            }
                            if (!voice.isBundledAsset) {
                                IconButton(onClick = { onDeleteVoice(voice) }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Xóa giọng")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun playPreviewAudio(samples: FloatArray, sampleRate: Int) {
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

    try {
        track.play()
        var offset = 0
        while (offset < samples.size) {
            val count = minOf(2048, samples.size - offset)
            val written = track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) break
            offset += written
        }
        track.stop()
    } finally {
        track.release()
    }
}

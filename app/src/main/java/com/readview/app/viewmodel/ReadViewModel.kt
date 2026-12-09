package com.readview.app.viewmodel

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.readview.app.data.PreferencesRepository
import com.readview.app.model.FileCategory
import com.readview.app.model.RecentFile
import com.readview.app.model.SearchHit
import com.readview.app.model.ThemeMode
import com.readview.app.model.ViewerContent
import com.readview.app.parser.OfficeAndTextParsers
import com.readview.app.parser.PdfEngine
import com.readview.app.util.FileClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ReadViewModel(application: Application) : AndroidViewModel(application) {

    private val prefsRepo = PreferencesRepository(application.applicationContext)

    val themeMode: StateFlow<ThemeMode> = prefsRepo.themeModeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThemeMode.SYSTEM)

    val recentFiles: StateFlow<List<RecentFile>> = prefsRepo.recentFilesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _viewerState = MutableStateFlow<ViewerContent>(ViewerContent.Idle)
    val viewerState: StateFlow<ViewerContent> = _viewerState.asStateFlow()

    private val _invertColors = MutableStateFlow(false)
    val invertColors: StateFlow<Boolean> = _invertColors.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchHits = MutableStateFlow<List<SearchHit>>(emptyList())
    val searchHits: StateFlow<List<SearchHit>> = _searchHits.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _activeSearchIndex = MutableStateFlow(0)
    val activeSearchIndex: StateFlow<Int> = _activeSearchIndex.asStateFlow()

    private var activePdfEngine: PdfEngine? = null
    private var openJob: Job? = null
    private var searchJob: Job? = null

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            prefsRepo.setThemeMode(mode)
        }
    }

    fun toggleInvertColors() {
        _invertColors.value = !_invertColors.value
    }

    fun closeDocument() {
        openJob?.cancel()
        searchJob?.cancel()
        activePdfEngine?.close()
        activePdfEngine = null
        _searchQuery.value = ""
        _searchHits.value = emptyList()
        _activeSearchIndex.value = 0
        _invertColors.value = false
        _viewerState.value = ViewerContent.Idle
    }

    fun removeRecent(uriString: String) {
        viewModelScope.launch {
            prefsRepo.removeRecentFile(uriString)
        }
    }

    fun clearAllRecents() {
        viewModelScope.launch {
            prefsRepo.clearAllRecents()
        }
    }

    fun openUri(uri: Uri, explicitMime: String? = null) {
        openJob?.cancel()
        searchJob?.cancel()
        activePdfEngine?.close()
        activePdfEngine = null
        _searchQuery.value = ""
        _searchHits.value = emptyList()
        _activeSearchIndex.value = 0

        openJob = viewModelScope.launch {
            val ctx = getApplication<Application>()

            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            val meta = FileClassifier.inspect(ctx, uri, explicitMime)
            _viewerState.value = ViewerContent.Loading(
                fileName = meta.displayName,
                progressMessage = "Opening ${meta.category.label}…"
            )

            prefsRepo.recordRecentFile(
                RecentFile(
                    uriString = uri.toString(),
                    displayName = meta.displayName,
                    mimeType = meta.mimeType,
                    category = meta.category,
                    lastOpenedEpochMs = System.currentTimeMillis(),
                    sizeBytes = meta.sizeBytes
                )
            )

            when (meta.category) {
                FileCategory.PDF -> {
                    val engine = PdfEngine(ctx, uri)
                    val openRes = engine.open()
                    openRes.fold(
                        onSuccess = { count ->
                            activePdfEngine = engine
                            _viewerState.value = ViewerContent.PdfContent(
                                uri = uri,
                                fileName = meta.displayName,
                                pageCount = count
                            )
                        },
                        onFailure = { err ->
                            engine.close()
                            _viewerState.value = ViewerContent.Unsupported(
                                uri = uri,
                                fileName = meta.displayName,
                                mimeType = meta.mimeType,
                                reason = friendlyError(err, "PDF")
                            )
                        }
                    )
                }

                FileCategory.WORD -> {
                    OfficeAndTextParsers.parseDocx(ctx, uri).fold(
                        onSuccess = { (blocks, partial) ->
                            _viewerState.value = ViewerContent.WordContent(
                                fileName = meta.displayName,
                                blocks = blocks,
                                isPartial = partial
                            )
                        },
                        onFailure = { err ->
                            _viewerState.value = ViewerContent.Unsupported(
                                uri = uri,
                                fileName = meta.displayName,
                                mimeType = meta.mimeType,
                                reason = friendlyError(err, "Word document")
                            )
                        }
                    )
                }

                FileCategory.EXCEL -> {
                    val isCsv = meta.mimeType.contains("csv") ||
                        meta.displayName.endsWith(".csv", true) ||
                        meta.displayName.endsWith(".tsv", true)
                    val isLegacyXls = !isCsv && (
                        meta.displayName.endsWith(".xls", true) ||
                            meta.mimeType == "application/vnd.ms-excel"
                        )

                    val result = when {
                        isCsv -> OfficeAndTextParsers.parseCsv(ctx, uri, meta.displayName)
                        isLegacyXls -> OfficeAndTextParsers.parseLegacyXls(ctx, uri, meta.displayName)
                        else -> OfficeAndTextParsers.parseXlsx(ctx, uri)
                    }

                    result.fold(
                        onSuccess = { (sheets, partial) ->
                            _viewerState.value = ViewerContent.ExcelContent(
                                fileName = meta.displayName,
                                sheets = sheets,
                                isPartial = partial
                            )
                        },
                        onFailure = { err ->
                            _viewerState.value = ViewerContent.Unsupported(
                                uri = uri,
                                fileName = meta.displayName,
                                mimeType = meta.mimeType,
                                reason = friendlyError(err, "spreadsheet")
                            )
                        }
                    )
                }

                FileCategory.POWERPOINT -> {
                    OfficeAndTextParsers.parsePptx(ctx, uri).fold(
                        onSuccess = { (slides, partial) ->
                            _viewerState.value = ViewerContent.PowerPointContent(
                                fileName = meta.displayName,
                                slides = slides,
                                isPartial = partial
                            )
                        },
                        onFailure = { err ->
                            _viewerState.value = ViewerContent.Unsupported(
                                uri = uri,
                                fileName = meta.displayName,
                                mimeType = meta.mimeType,
                                reason = friendlyError(err, "presentation")
                            )
                        }
                    )
                }

                FileCategory.TEXT -> {
                    OfficeAndTextParsers.parseTextFile(ctx, uri).fold(
                        onSuccess = { (lines, truncated) ->
                            _viewerState.value = ViewerContent.TextContent(
                                fileName = meta.displayName,
                                lines = lines,
                                isTruncated = truncated
                            )
                        },
                        onFailure = { err ->
                            _viewerState.value = ViewerContent.Unsupported(
                                uri = uri,
                                fileName = meta.displayName,
                                mimeType = meta.mimeType,
                                reason = friendlyError(err, "text file")
                            )
                        }
                    )
                }

                FileCategory.IMAGE -> {
                    _viewerState.value = ViewerContent.ImageContent(
                        uri = uri,
                        fileName = meta.displayName,
                        mimeType = meta.mimeType
                    )
                }

                FileCategory.UNSUPPORTED -> {
                    _viewerState.value = ViewerContent.Unsupported(
                        uri = uri,
                        fileName = meta.displayName,
                        mimeType = meta.mimeType,
                        reason = "ReadView does not support previewing ${meta.mimeType} files."
                    )
                }
            }
        }
    }

    suspend fun renderPdfPage(pageIndex: Int, widthPx: Int): Bitmap? {
        return activePdfEngine?.renderPage(pageIndex, widthPx)
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _searchHits.value = emptyList()
            _activeSearchIndex.value = 0
            _isSearching.value = false
            return
        }

        val currentContent = _viewerState.value
        searchJob = viewModelScope.launch(Dispatchers.Default) {
            _isSearching.value = true
            val hits = when (currentContent) {
                is ViewerContent.PdfContent -> {
                    activePdfEngine?.search(trimmed).orEmpty()
                }
                is ViewerContent.WordContent -> {
                    buildList {
                        currentContent.blocks.forEachIndexed { idx, block ->
                            val fullText = block.tableRows
                                ?.joinToString(" | ") { it.joinToString(" ") }
                                ?: block.text
                            if (fullText.contains(trimmed, ignoreCase = true)) {
                                add(
                                    SearchHit(
                                        locationLabel = "Section ${idx + 1}",
                                        lineIndex = idx,
                                        previewSnippet = fullText.take(90)
                                    )
                                )
                            }
                        }
                    }.take(250)
                }
                is ViewerContent.ExcelContent -> {
                    buildList {
                        currentContent.sheets.forEachIndexed { sIdx, sheet ->
                            sheet.rows.forEachIndexed { rIdx, row ->
                                row.forEachIndexed { cIdx, cell ->
                                    if (cell.contains(trimmed, ignoreCase = true)) {
                                        add(
                                            SearchHit(
                                                locationLabel = "${sheet.name} · R${rIdx + 1}C${cIdx + 1}",
                                                sheetIndex = sIdx,
                                                rowIndex = rIdx,
                                                previewSnippet = cell.take(80)
                                            )
                                        )
                                    }
                                    if (size >= 250) return@buildList
                                }
                            }
                        }
                    }
                }
                is ViewerContent.PowerPointContent -> {
                    buildList {
                        currentContent.slides.forEachIndexed { idx, slide ->
                            val combined = "${slide.title}\n${slide.bodyParagraphs.joinToString("\n")}\n${slide.notes}"
                            if (combined.contains(trimmed, ignoreCase = true)) {
                                add(
                                    SearchHit(
                                        locationLabel = "Slide ${slide.slideNumber}",
                                        slideIndex = idx,
                                        previewSnippet = slide.title.take(80)
                                    )
                                )
                            }
                        }
                    }.take(250)
                }
                is ViewerContent.TextContent -> {
                    buildList {
                        currentContent.lines.forEachIndexed { idx, line ->
                            if (line.contains(trimmed, ignoreCase = true)) {
                                add(
                                    SearchHit(
                                        locationLabel = "Line ${idx + 1}",
                                        lineIndex = idx,
                                        previewSnippet = line.trim().take(90)
                                    )
                                )
                                if (size >= 250) return@buildList
                            }
                        }
                    }
                }
                else -> emptyList()
            }
            _searchHits.value = hits
            _activeSearchIndex.value = 0
            _isSearching.value = false
        }
    }

    fun stepSearchHit(delta: Int): SearchHit? {
        val list = _searchHits.value
        if (list.isEmpty()) return null
        val next = (_activeSearchIndex.value + delta + list.size) % list.size
        _activeSearchIndex.value = next
        return list[next]
    }

    private fun friendlyError(err: Throwable, label: String): String {
        return when (err) {
            is SecurityException -> err.message ?: "This $label is password-protected or access was denied."
            is OutOfMemoryError -> "This $label is too large for available device memory."
            else -> err.message ?: "Unable to read this $label. The file may be damaged or unsupported."
        }
    }

    override fun onCleared() {
        activePdfEngine?.close()
        super.onCleared()
    }
}

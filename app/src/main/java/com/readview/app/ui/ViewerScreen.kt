package com.readview.app.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.InvertColors
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.readview.app.model.SearchHit
import com.readview.app.model.ViewerContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val InvertColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    content: ViewerContent,
    invertColors: Boolean,
    searchQuery: String,
    searchHits: List<SearchHit>,
    isSearching: Boolean,
    activeSearchIndex: Int,
    onToggleInvert: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onStepSearch: (Int) -> SearchHit?,
    renderPdfPage: suspend (Int, Int) -> Bitmap?,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    var showSearchBar by remember { mutableStateOf(false) }
    var showPageJumpDialog by remember { mutableStateOf(false) }
    var jumpTargetPage by remember { mutableIntStateOf(-1) }
    var jumpTargetIndex by remember { mutableIntStateOf(-1) }
    var selectedSheetIndex by remember { mutableIntStateOf(0) }

    val title = when (content) {
        is ViewerContent.Loading -> content.fileName
        is ViewerContent.PdfContent -> content.fileName
        is ViewerContent.WordContent -> content.fileName
        is ViewerContent.ExcelContent -> content.fileName
        is ViewerContent.PowerPointContent -> content.fileName
        is ViewerContent.TextContent -> content.fileName
        is ViewerContent.ImageContent -> content.fileName
        is ViewerContent.Unsupported -> content.fileName
        ViewerContent.Idle -> "ReadView"
    }

    val supportsSearch = content is ViewerContent.PdfContent ||
        content is ViewerContent.WordContent ||
        content is ViewerContent.ExcelContent ||
        content is ViewerContent.PowerPointContent ||
        content is ViewerContent.TextContent

    val supportsInvert = content is ViewerContent.PdfContent ||
        content is ViewerContent.PowerPointContent ||
        content is ViewerContent.ImageContent

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
                    },
                    title = {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    actions = {
                        if (content is ViewerContent.PdfContent) {
                            IconButton(onClick = { showPageJumpDialog = true }) {
                                Icon(Icons.Outlined.Tag, contentDescription = "Jump to page")
                            }
                        }
                        if (supportsInvert) {
                            IconButton(onClick = onToggleInvert) {
                                Icon(
                                    imageVector = Icons.Outlined.InvertColors,
                                    contentDescription = "Invert colors",
                                    tint = if (invertColors) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                        if (supportsSearch) {
                            IconButton(onClick = {
                                showSearchBar = !showSearchBar
                                if (!showSearchBar) onSearchQueryChange("")
                            }) {
                                Icon(Icons.Outlined.Search, contentDescription = "Search inside file")
                            }
                        }
                    }
                )

                if (showSearchBar && supportsSearch) {
                    SearchBarHeader(
                        query = searchQuery,
                        hits = searchHits,
                        isSearching = isSearching,
                        activeIndex = activeSearchIndex,
                        onQueryChange = onSearchQueryChange,
                        onPrev = {
                            onStepSearch(-1)?.let { hit ->
                                jumpTargetPage = hit.pageIndex
                                selectedSheetIndex = hit.sheetIndex
                                jumpTargetIndex = when (content) {
                                    is ViewerContent.ExcelContent -> hit.rowIndex
                                    is ViewerContent.PowerPointContent -> hit.slideIndex
                                    else -> hit.lineIndex
                                }
                            }
                        },
                        onNext = {
                            onStepSearch(1)?.let { hit ->
                                jumpTargetPage = hit.pageIndex
                                selectedSheetIndex = hit.sheetIndex
                                jumpTargetIndex = when (content) {
                                    is ViewerContent.ExcelContent -> hit.rowIndex
                                    is ViewerContent.PowerPointContent -> hit.slideIndex
                                    else -> hit.lineIndex
                                }
                            }
                        },
                        onClose = {
                            showSearchBar = false
                            onSearchQueryChange("")
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (content) {
                is ViewerContent.Loading -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = content.progressMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                is ViewerContent.PdfContent -> {
                    PdfViewerBody(
                        pageCount = content.pageCount,
                        invertColors = invertColors,
                        searchHits = searchHits,
                        activeHit = searchHits.getOrNull(activeSearchIndex),
                        jumpToPage = jumpTargetPage,
                        onJumpHandled = { jumpTargetPage = -1 },
                        renderPage = renderPdfPage
                    )
                }

                is ViewerContent.WordContent -> {
                    WordViewerBody(
                        content = content,
                        searchQuery = searchQuery,
                        jumpToIndex = jumpTargetIndex,
                        onJumpHandled = { jumpTargetIndex = -1 }
                    )
                }

                is ViewerContent.ExcelContent -> {
                    ExcelViewerBody(
                        content = content,
                        selectedSheetIndex = selectedSheetIndex,
                        onSelectSheet = { selectedSheetIndex = it },
                        searchQuery = searchQuery,
                        jumpToRow = jumpTargetIndex,
                        onJumpHandled = { jumpTargetIndex = -1 }
                    )
                }

                is ViewerContent.PowerPointContent -> {
                    PowerPointViewerBody(
                        content = content,
                        invertColors = invertColors,
                        searchQuery = searchQuery,
                        jumpToSlide = jumpTargetIndex,
                        onJumpHandled = { jumpTargetIndex = -1 }
                    )
                }

                is ViewerContent.TextContent -> {
                    TextViewerBody(
                        content = content,
                        searchQuery = searchQuery,
                        jumpToLine = jumpTargetIndex,
                        onJumpHandled = { jumpTargetIndex = -1 }
                    )
                }

                is ViewerContent.ImageContent -> {
                    ImageViewerBody(
                        uri = content.uri,
                        invertColors = invertColors
                    )
                }

                is ViewerContent.Unsupported -> {
                    UnsupportedFileBody(content = content)
                }

                ViewerContent.Idle -> Unit
            }
        }
    }

    if (showPageJumpDialog && content is ViewerContent.PdfContent) {
        var pageInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPageJumpDialog = false },
            title = { Text("Jump to page") },
            text = {
                OutlinedTextField(
                    value = pageInput,
                    onValueChange = { input -> pageInput = input.filter { it.isDigit() } },
                    label = { Text("Page (1 – ${content.pageCount})") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = pageInput.toIntOrNull()
                        if (target != null && target in 1..content.pageCount) {
                            jumpTargetPage = target - 1
                        }
                        showPageJumpDialog = false
                    }
                ) {
                    Text("Go")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPageJumpDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SearchBarHeader(
    query: String,
    hits: List<SearchHit>,
    isSearching: Boolean,
    activeIndex: Int,
    onQueryChange: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Find in file…") },
                    singleLine = true
                )
                Spacer(Modifier.width(6.dp))
                IconButton(onClick = onPrev, enabled = hits.isNotEmpty()) {
                    Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Previous match")
                }
                IconButton(onClick = onNext, enabled = hits.isNotEmpty()) {
                    Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Next match")
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close search")
                }
            }
            if (query.isNotBlank()) {
                val status = when {
                    isSearching -> "Searching…"
                    hits.isEmpty() -> "No matches"
                    else -> {
                        val active = hits.getOrNull(activeIndex)
                        "Match ${activeIndex + 1} of ${hits.size}" +
                            (active?.let { " · ${it.locationLabel}" } ?: "")
                    }
                }
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun PdfViewerBody(
    pageCount: Int,
    invertColors: Boolean,
    searchHits: List<SearchHit>,
    activeHit: SearchHit?,
    jumpToPage: Int,
    onJumpHandled: () -> Unit,
    renderPage: suspend (Int, Int) -> Bitmap?
) {
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val screenWidthPx = with(LocalDensity.current) {
        LocalConfiguration.current.screenWidthDp.dp.toPx().toInt()
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(jumpToPage) {
        if (jumpToPage in 0 until pageCount) {
            listState.scrollToItem(jumpToPage)
            onJumpHandled()
        }
    }

    LaunchedEffect(activeHit) {
        if (activeHit != null && activeHit.pageIndex in 0 until pageCount) {
            coroutineScope.launch {
                listState.animateScrollToItem(activeHit.pageIndex)
            }
        }
    }

    val matchingPages = remember(searchHits) { searchHits.map { it.pageIndex }.toSet() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(1f, 4f)
                    scale = newScale
                    offset = if (newScale > 1.01f) {
                        Offset(
                            x = (offset.x + pan.x).coerceIn(-1200f, 1200f),
                            y = (offset.y + pan.y).coerceIn(-1200f, 1200f)
                        )
                    } else {
                        Offset.Zero
                    }
                }
            }
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(pageCount, key = { it }) { pageIndex ->
                val bitmap by produceState<Bitmap?>(initialValue = null, pageIndex, screenWidthPx) {
                    value = renderPage(pageIndex, screenWidthPx)
                }
                val isSearchMatch = pageIndex in matchingPages
                val isActiveMatch = activeHit?.pageIndex == pageIndex

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isSearchMatch) {
                                Modifier.border(
                                    width = if (isActiveMatch) 3.dp else 1.5.dp,
                                    color = if (isActiveMatch) Color(0xFFF59E0B) else Color(0xFF38BDF8),
                                    shape = RoundedCornerShape(8.dp)
                                )
                            } else Modifier
                        ),
                    shape = RoundedCornerShape(8.dp),
                    shadowElevation = 2.dp
                ) {
                    Column {
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap!!.asImageBitmap(),
                                contentDescription = "Page ${pageIndex + 1}",
                                modifier = Modifier.fillMaxWidth(),
                                contentScale = ContentScale.FillWidth,
                                colorFilter = if (invertColors) InvertColorFilter else null
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.75f)
                                    .background(Color.White),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(28.dp))
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Page ${pageIndex + 1} of $pageCount",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (isSearchMatch) {
                                Text(
                                    text = "Match found",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFD97706),
                                    fontWeight = FontWeight.SemiBold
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
private fun WordViewerBody(
    content: ViewerContent.WordContent,
    searchQuery: String,
    jumpToIndex: Int,
    onJumpHandled: () -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(jumpToIndex) {
        if (jumpToIndex in content.blocks.indices) {
            listState.animateScrollToItem(jumpToIndex)
            onJumpHandled()
        }
    }

    SelectionContainer {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            itemsIndexed(content.blocks) { _, block ->
                if (block.tableRows != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                    ) {
                        block.tableRows.forEachIndexed { rIdx, row ->
                            Row(
                                modifier = Modifier.background(
                                    if (rIdx == 0) MaterialTheme.colorScheme.surfaceVariant
                                    else MaterialTheme.colorScheme.surface
                                )
                            ) {
                                row.forEach { cell ->
                                    Text(
                                        text = highlightText(cell, searchQuery),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier
                                            .width(140.dp)
                                            .padding(8.dp)
                                    )
                                }
                            }
                            if (rIdx < block.tableRows.lastIndex) {
                                HorizontalDivider()
                            }
                        }
                    }
                } else {
                    val style = when {
                        block.isHeading && block.headingLevel <= 1 -> MaterialTheme.typography.headlineSmall
                        block.isHeading -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.bodyLarge
                    }
                    val prefix = if (block.isBullet) "•  " else ""
                    Text(
                        text = highlightText(prefix + block.text, searchQuery),
                        style = style,
                        fontWeight = if (block.isHeading) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun ExcelViewerBody(
    content: ViewerContent.ExcelContent,
    selectedSheetIndex: Int,
    onSelectSheet: (Int) -> Unit,
    searchQuery: String,
    jumpToRow: Int,
    onJumpHandled: () -> Unit
) {
    val safeIndex = selectedSheetIndex.coerceIn(0, (content.sheets.size - 1).coerceAtLeast(0))
    val currentSheet = content.sheets.getOrNull(safeIndex) ?: return
    val listState = rememberLazyListState()
    val horizontalScroll = rememberScrollState()

    LaunchedEffect(jumpToRow) {
        if (jumpToRow in currentSheet.rows.indices) {
            listState.animateScrollToItem(jumpToRow)
            onJumpHandled()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (content.sheets.size > 1) {
            ScrollableTabRow(selectedTabIndex = safeIndex, edgePadding = 12.dp) {
                content.sheets.forEachIndexed { index, sheet ->
                    Tab(
                        selected = index == safeIndex,
                        onClick = { onSelectSheet(index) },
                        text = { Text(sheet.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(horizontalScroll),
            contentPadding = PaddingValues(8.dp)
        ) {
            itemsIndexed(currentSheet.rows) { rowIndex, row ->
                Row(
                    modifier = Modifier
                        .background(
                            if (rowIndex == 0) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            else if (rowIndex % 2 == 1) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            else MaterialTheme.colorScheme.surface
                        )
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(
                        text = "${rowIndex + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .width(44.dp)
                            .padding(8.dp)
                    )
                    row.forEach { cell ->
                        Text(
                            text = highlightText(cell, searchQuery),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (rowIndex == 0) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .width(150.dp)
                                .padding(8.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PowerPointViewerBody(
    content: ViewerContent.PowerPointContent,
    invertColors: Boolean,
    searchQuery: String,
    jumpToSlide: Int,
    onJumpHandled: () -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(jumpToSlide) {
        if (jumpToSlide in content.slides.indices) {
            listState.animateScrollToItem(jumpToSlide)
            onJumpHandled()
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        itemsIndexed(content.slides) { _, slide ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (invertColors) Color(0xFF090D16) else MaterialTheme.colorScheme.surface
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "SLIDE ${slide.slideNumber}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = highlightText(slide.title, searchQuery),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (invertColors) Color.White else MaterialTheme.colorScheme.onSurface
                    )

                    if (slide.bodyParagraphs.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        slide.bodyParagraphs.forEach { para ->
                            Text(
                                text = highlightText("• $para", searchQuery),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (invertColors) Color(0xFFE2E8F0) else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                        }
                    }

                    slide.imageBytesList.forEach { imgBytes ->
                        val bmp = remember(imgBytes) {
                            runCatching { BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size) }.getOrNull()
                        }
                        if (bmp != null) {
                            Spacer(Modifier.height(10.dp))
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Slide ${slide.slideNumber} visual",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp)),
                                contentScale = ContentScale.FillWidth,
                                colorFilter = if (invertColors) InvertColorFilter else null
                            )
                        }
                    }

                    if (slide.notes.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Speaker notes: ${slide.notes}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TextViewerBody(
    content: ViewerContent.TextContent,
    searchQuery: String,
    jumpToLine: Int,
    onJumpHandled: () -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(jumpToLine) {
        if (jumpToLine in content.lines.indices) {
            listState.animateScrollToItem(jumpToLine)
            onJumpHandled()
        }
    }

    SelectionContainer {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(rememberScrollState()),
            contentPadding = PaddingValues(12.dp)
        ) {
            itemsIndexed(content.lines) { idx, line ->
                Row(modifier = Modifier.padding(vertical = 1.dp)) {
                    Text(
                        text = "${idx + 1}".padStart(4, ' '),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                    Text(
                        text = highlightText(line, searchQuery),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                }
            }
        }
    }
}

@Composable
private fun ImageViewerBody(
    uri: Uri,
    invertColors: Boolean
) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    val drawableState by produceState<android.graphics.drawable.Drawable?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                    val maxDim = maxOf(info.size.width, info.size.height)
                    if (maxDim > 2048) {
                        val ratio = 2048f / maxDim
                        decoder.setTargetSize(
                            (info.size.width * ratio).toInt().coerceAtLeast(1),
                            (info.size.height * ratio).toInt().coerceAtLeast(1)
                        )
                    }
                }
            }.getOrNull()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(1f, 5f)
                    scale = newScale
                    offset = if (newScale > 1.01f) {
                        Offset(
                            x = (offset.x + pan.x).coerceIn(-1500f, 1500f),
                            y = (offset.y + pan.y).coerceIn(-1500f, 1500f)
                        )
                    } else {
                        Offset.Zero
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val drawable = drawableState
        if (drawable == null) {
            CircularProgressIndicator(color = Color.White)
        } else {
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageDrawable(drawable)
                        if (drawable is AnimatedImageDrawable) {
                            drawable.start()
                        }
                    }
                },
                update = { view ->
                    view.setImageDrawable(drawable)
                    view.colorFilter = if (invertColors) {
                        android.graphics.ColorMatrixColorFilter(
                            floatArrayOf(
                                -1f, 0f, 0f, 0f, 255f,
                                0f, -1f, 0f, 0f, 255f,
                                0f, 0f, -1f, 0f, 255f,
                                0f, 0f, 0f, 1f, 0f
                            )
                        )
                    } else null
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
            )
        }
    }
}

@Composable
private fun UnsupportedFileBody(content: ViewerContent.Unsupported) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Can't preview this file",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = content.reason,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(content.uri, content.mimeType)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching {
                    context.startActivity(Intent.createChooser(intent, "Open with another app"))
                }
            },
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Outlined.OpenInNew, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Open with another app")
        }
    }
}

private fun highlightText(text: String, query: String) = buildAnnotatedString {
    val needle = query.trim()
    if (needle.isEmpty()) {
        append(text)
        return@buildAnnotatedString
    }
    var cursor = 0
    while (cursor < text.length) {
        val idx = text.indexOf(needle, startIndex = cursor, ignoreCase = true)
        if (idx < 0) {
            append(text.substring(cursor))
            break
        }
        append(text.substring(cursor, idx))
        withStyle(
            SpanStyle(
                background = Color(0xFFFDE047),
                color = Color(0xFF0F172A),
                fontWeight = FontWeight.Bold
            )
        ) {
            append(text.substring(idx, idx + needle.length))
        }
        cursor = idx + needle.length
    }
}

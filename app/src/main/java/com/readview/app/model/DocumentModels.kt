package com.readview.app.model

import android.net.Uri

enum class FileCategory(val label: String) {
    PDF("PDF Document"),
    WORD("Word Document"),
    EXCEL("Spreadsheet"),
    POWERPOINT("Presentation"),
    TEXT("Text / Code"),
    IMAGE("Image"),
    UNSUPPORTED("Unsupported File")
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

data class RecentFile(
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val category: FileCategory,
    val lastOpenedEpochMs: Long,
    val sizeBytes: Long
)

data class SearchHit(
    val locationLabel: String,
    val pageIndex: Int = 0,
    val sheetIndex: Int = 0,
    val rowIndex: Int = 0,
    val slideIndex: Int = 0,
    val lineIndex: Int = 0,
    val previewSnippet: String
)

data class DocxBlock(
    val text: String,
    val isHeading: Boolean = false,
    val headingLevel: Int = 0,
    val isBullet: Boolean = false,
    val tableRows: List<List<String>>? = null
)

data class SheetData(
    val name: String,
    val rows: List<List<String>>
)

data class SlideData(
    val slideNumber: Int,
    val title: String,
    val bodyParagraphs: List<String>,
    val notes: String,
    val imageBytesList: List<ByteArray>
)

sealed interface ViewerContent {
    data object Idle : ViewerContent
    data class Loading(val fileName: String, val progressMessage: String) : ViewerContent

    data class PdfContent(
        val uri: Uri,
        val fileName: String,
        val pageCount: Int
    ) : ViewerContent

    data class WordContent(
        val fileName: String,
        val blocks: List<DocxBlock>,
        val isPartial: Boolean = false
    ) : ViewerContent

    data class ExcelContent(
        val fileName: String,
        val sheets: List<SheetData>,
        val isPartial: Boolean = false
    ) : ViewerContent

    data class PowerPointContent(
        val fileName: String,
        val slides: List<SlideData>,
        val isPartial: Boolean = false
    ) : ViewerContent

    data class TextContent(
        val fileName: String,
        val lines: List<String>,
        val isTruncated: Boolean = false
    ) : ViewerContent

    data class ImageContent(
        val uri: Uri,
        val fileName: String,
        val mimeType: String
    ) : ViewerContent

    data class Unsupported(
        val uri: Uri,
        val fileName: String,
        val mimeType: String,
        val reason: String
    ) : ViewerContent
}

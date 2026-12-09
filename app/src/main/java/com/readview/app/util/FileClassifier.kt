package com.readview.app.util

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.readview.app.model.FileCategory

data class FileMetadata(
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val category: FileCategory
)

object FileClassifier {

    private val textExtensions = setOf(
        "txt", "md", "markdown", "json", "xml", "log", "yaml", "yml",
        "kt", "java", "py", "js", "ts", "html", "htm", "css", "c", "cpp",
        "h", "rs", "go", "sh", "gradle", "kts", "properties", "ini", "toml", "sql"
    )

    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

    fun inspect(context: Context, uri: Uri, explicitMime: String? = null): FileMetadata {
        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Untitled"
        var sizeBytes = -1L

        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }
        }

        val resolvedMime = (explicitMime ?: context.contentResolver.getType(uri) ?: "")
            .lowercase()
            .substringBefore(';')
            .trim()

        val ext = displayName.substringAfterLast('.', "").lowercase()
        val category = classify(resolvedMime, ext)

        return FileMetadata(
            displayName = displayName,
            mimeType = resolvedMime.ifBlank { guessMimeFromExtension(ext) },
            sizeBytes = sizeBytes,
            category = category
        )
    }

    fun classify(mime: String, ext: String): FileCategory {
        return when {
            mime == "application/pdf" || ext == "pdf" -> FileCategory.PDF

            mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ||
                ext == "docx" -> FileCategory.WORD

            mime == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" ||
                mime == "application/vnd.ms-excel" ||
                mime == "text/csv" ||
                mime == "text/comma-separated-values" ||
                ext in setOf("xlsx", "xls", "csv", "tsv") -> FileCategory.EXCEL

            mime == "application/vnd.openxmlformats-officedocument.presentationml.presentation" ||
                ext == "pptx" -> FileCategory.POWERPOINT

            mime.startsWith("image/") || ext in imageExtensions -> FileCategory.IMAGE

            mime.startsWith("text/") ||
                mime in setOf("application/json", "application/xml", "application/javascript") ||
                ext in textExtensions -> FileCategory.TEXT

            else -> FileCategory.UNSUPPORTED
        }
    }

    private fun guessMimeFromExtension(ext: String): String = when (ext) {
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "xls" -> "application/vnd.ms-excel"
        "csv" -> "text/csv"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "json" -> "application/json"
        "xml" -> "application/xml"
        else -> "application/octet-stream"
    }
}

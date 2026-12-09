package com.readview.app.parser

import android.content.Context
import android.net.Uri
import android.util.Xml
import com.readview.app.model.DocxBlock
import com.readview.app.model.SheetData
import com.readview.app.model.SlideData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

object OfficeAndTextParsers {

    private const val MAX_ZIP_ENTRY_BYTES = 16 * 1024 * 1024
    private const val MAX_SLIDE_IMAGE_BYTES = 2 * 1024 * 1024

    suspend fun parseTextFile(
        context: Context,
        uri: Uri,
        maxLines: Int = 15_000
    ): Result<Pair<List<String>, Boolean>> = withContext(Dispatchers.IO) {
        runCatching {
            val lines = ArrayList<String>(256)
            var truncated = false
            context.contentResolver.openInputStream(uri)?.use { raw ->
                BufferedReader(InputStreamReader(raw, StandardCharsets.UTF_8), 16 * 1024).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (lines.size >= maxLines) {
                            truncated = true
                            break
                        }
                        lines.add(line)
                    }
                }
            } ?: throw IllegalStateException("Unable to open text stream")
            lines to truncated
        }
    }

    suspend fun parseDocx(
        context: Context,
        uri: Uri,
        maxBlocks: Int = 5_000
    ): Result<Pair<List<DocxBlock>, Boolean>> = withContext(Dispatchers.IO) {
        runCatching {
            var documentXml: ByteArray? = null
            var isEncrypted = false

            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val name = entry.name
                        if (name.equals("EncryptionInfo", ignoreCase = true) ||
                            name.equals("EncryptedPackage", ignoreCase = true)
                        ) {
                            isEncrypted = true
                            break
                        }
                        if (name == "word/document.xml") {
                            documentXml = readBoundedBytes(zis, MAX_ZIP_ENTRY_BYTES)
                            break
                        }
                    }
                }
            } ?: throw IllegalStateException("Unable to open DOCX stream")

            if (isEncrypted) {
                throw SecurityException("This Word document is password-protected.")
            }
            val xmlBytes = documentXml ?: throw IllegalArgumentException("Invalid or corrupt DOCX archive.")

            val blocks = ArrayList<DocxBlock>(128)
            var truncated = false

            val parser = Xml.newPullParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
                setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
            }

            var inParagraph = false
            var inTable = false
            var inTableRow = false
            var inTableCell = false
            var isHeading = false
            var headingLevel = 0
            var isBullet = false

            val paraBuilder = StringBuilder()
            val cellBuilder = StringBuilder()
            val currentRow = mutableListOf<String>()
            val currentTable = mutableListOf<List<String>>()

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (blocks.size >= maxBlocks) {
                    truncated = true
                    break
                }
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name) {
                            "w:tbl" -> {
                                inTable = true
                                currentTable.clear()
                            }
                            "w:tr" -> if (inTable) {
                                inTableRow = true
                                currentRow.clear()
                            }
                            "w:tc" -> if (inTableRow) {
                                inTableCell = true
                                cellBuilder.clear()
                            }
                            "w:p" -> {
                                inParagraph = true
                                paraBuilder.clear()
                                isHeading = false
                                headingLevel = 0
                                isBullet = false
                            }
                            "w:pStyle" -> if (inParagraph) {
                                val styleVal = parser.getAttributeValue(null, "w:val").orEmpty()
                                if (styleVal.startsWith("Heading", ignoreCase = true) ||
                                    styleVal.equals("Title", ignoreCase = true)
                                ) {
                                    isHeading = true
                                    headingLevel = styleVal.filter { it.isDigit() }.toIntOrNull() ?: 1
                                }
                            }
                            "w:numPr" -> if (inParagraph) {
                                isBullet = true
                            }
                            "w:t" -> {
                                val text = runCatching { parser.nextText() }.getOrDefault("")
                                if (inTableCell) cellBuilder.append(text)
                                else if (inParagraph) paraBuilder.append(text)
                            }
                            "w:tab" -> {
                                if (inTableCell) cellBuilder.append("  ")
                                else if (inParagraph) paraBuilder.append("    ")
                            }
                            "w:br" -> {
                                if (inTableCell) cellBuilder.append("\n")
                                else if (inParagraph) paraBuilder.append("\n")
                            }
                        }
                    }

                    XmlPullParser.END_TAG -> {
                        when (parser.name) {
                            "w:p" -> {
                                if (inParagraph && !inTableCell) {
                                    val text = paraBuilder.toString().trim()
                                    if (text.isNotEmpty()) {
                                        blocks.add(
                                            DocxBlock(
                                                text = text,
                                                isHeading = isHeading,
                                                headingLevel = headingLevel,
                                                isBullet = isBullet
                                            )
                                        )
                                    }
                                } else if (inTableCell && cellBuilder.isNotEmpty()) {
                                    cellBuilder.append(" ")
                                }
                                inParagraph = false
                            }
                            "w:tc" -> if (inTableCell) {
                                currentRow.add(cellBuilder.toString().trim())
                                inTableCell = false
                            }
                            "w:tr" -> if (inTableRow) {
                                if (currentRow.isNotEmpty()) {
                                    currentTable.add(currentRow.toList())
                                }
                                inTableRow = false
                            }
                            "w:tbl" -> if (inTable) {
                                if (currentTable.isNotEmpty()) {
                                    blocks.add(
                                        DocxBlock(
                                            text = "",
                                            tableRows = currentTable.toList()
                                        )
                                    )
                                }
                                inTable = false
                            }
                        }
                    }
                }
                eventType = parser.next()
            }

            if (blocks.isEmpty()) {
                blocks.add(DocxBlock(text = "(Document contains no readable text)"))
            }
            blocks to truncated
        }
    }

    suspend fun parseCsv(
        context: Context,
        uri: Uri,
        fileName: String,
        maxRows: Int = 5_000
    ): Result<Pair<List<SheetData>, Boolean>> = withContext(Dispatchers.IO) {
        runCatching {
            val delimiter = if (fileName.endsWith(".tsv", ignoreCase = true)) '\t' else ','
            val rows = ArrayList<List<String>>(128)
            var truncated = false

            context.contentResolver.openInputStream(uri)?.use { raw ->
                BufferedReader(InputStreamReader(raw, StandardCharsets.UTF_8), 16 * 1024).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (rows.size >= maxRows) {
                            truncated = true
                            break
                        }
                        rows.add(parseCsvLine(line, delimiter))
                    }
                }
            } ?: throw IllegalStateException("Unable to open CSV stream")

            val sheetName = fileName.substringBeforeLast('.').ifBlank { "Sheet1" }
            listOf(SheetData(name = sheetName, rows = rows)) to truncated
        }
    }

    private fun parseCsvLine(line: String, delimiter: Char): List<String> {
        val cells = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    sb.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    delimiter -> {
                        cells.add(sb.toString())
                        sb.clear()
                    }
                    else -> sb.append(c)
                }
            }
            i++
        }
        cells.add(sb.toString())
        return cells
    }

    suspend fun parseXlsx(
        context: Context,
        uri: Uri,
        maxRowsPerSheet: Int = 3_000
    ): Result<Pair<List<SheetData>, Boolean>> = withContext(Dispatchers.IO) {
        runCatching {
            var workbookXml: ByteArray? = null
            var sharedStringsXml: ByteArray? = null
            val worksheetEntries = mutableMapOf<String, ByteArray>()
            var isEncrypted = false

            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val name = entry.name
                        if (name.equals("EncryptionInfo", ignoreCase = true) ||
                            name.equals("EncryptedPackage", ignoreCase = true)
                        ) {
                            isEncrypted = true
                            break
                        }
                        when {
                            name == "xl/workbook.xml" -> workbookXml = readBoundedBytes(zis, MAX_ZIP_ENTRY_BYTES)
                            name == "xl/sharedStrings.xml" -> sharedStringsXml = readBoundedBytes(zis, MAX_ZIP_ENTRY_BYTES)
                            name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml") -> {
                                worksheetEntries[name] = readBoundedBytes(zis, MAX_ZIP_ENTRY_BYTES)
                            }
                        }
                    }
                }
            } ?: throw IllegalStateException("Unable to open XLSX stream")

            if (isEncrypted) {
                throw SecurityException("This Excel workbook is password-protected.")
            }
            if (worksheetEntries.isEmpty()) {
                throw IllegalArgumentException("Invalid or corrupt XLSX archive.")
            }

            val sharedStrings = sharedStringsXml?.let { parseSharedStrings(it) } ?: emptyList()
            val sheetNames = workbookXml?.let { parseWorkbookSheetNames(it) } ?: emptyList()

            val sortedSheetFiles = worksheetEntries.keys.sortedBy { path ->
                path.substringAfter("sheet").substringBefore(".xml").toIntOrNull() ?: Int.MAX_VALUE
            }

            var anyTruncated = false
            val sheets = sortedSheetFiles.mapIndexed { idx, path ->
                val title = sheetNames.getOrNull(idx) ?: "Sheet ${idx + 1}"
                val (rows, truncated) = parseWorksheetXml(
                    xmlBytes = worksheetEntries.getValue(path),
                    sharedStrings = sharedStrings,
                    maxRows = maxRowsPerSheet
                )
                if (truncated) anyTruncated = true
                SheetData(name = title, rows = rows)
            }

            sheets to anyTruncated
        }
    }

    suspend fun parseLegacyXls(
        context: Context,
        uri: Uri,
        fileName: String
    ): Result<Pair<List<SheetData>, Boolean>> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use {
                readBoundedBytes(it, 8 * 1024 * 1024)
            } ?: throw IllegalStateException("Unable to open XLS stream")

            if (bytes.size < 512 ||
                bytes[0] != 0xD0.toByte() ||
                bytes[1] != 0xCF.toByte()
            ) {
                throw IllegalArgumentException("Invalid or corrupt legacy XLS file.")
            }

            val extractedTokens = extractStringsFromBiff(bytes)
            if (extractedTokens.isEmpty()) {
                throw SecurityException("Could not extract readable cells (file may be encrypted).")
            }

            val rows = extractedTokens.chunked(6)
            val title = fileName.substringBeforeLast('.').ifBlank { "Workbook" }
            listOf(SheetData(name = title, rows = rows)) to (extractedTokens.size >= 6_000)
        }
    }

    private fun extractStringsFromBiff(bytes: ByteArray): List<String> {
        val result = ArrayList<String>(256)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 512
        while (pos + 4 < bytes.size && result.size < 6_000) {
            val recId = buffer.getShort(pos).toInt() and 0xFFFF
            val recLen = buffer.getShort(pos + 2).toInt() and 0xFFFF
            if (recLen <= 0 || pos + 4 + recLen > bytes.size) {
                pos += 4
                continue
            }
            if (recId == 0x00FC && recLen > 8) {
                var p = pos + 12
                val end = pos + 4 + recLen
                while (p + 3 < end && result.size < 6_000) {
                    val charCount = buffer.getShort(p).toInt() and 0xFFFF
                    val flags = bytes[p + 2].toInt() and 0xFF
                    p += 3
                    val isWide = (flags and 0x01) != 0
                    val hasRich = (flags and 0x08) != 0
                    val hasExt = (flags and 0x04) != 0
                    val richRuns = if (hasRich && p + 2 <= end) {
                        val v = buffer.getShort(p).toInt() and 0xFFFF
                        p += 2
                        v
                    } else 0
                    val extLen = if (hasExt && p + 4 <= end) {
                        val v = buffer.getInt(p)
                        p += 4
                        v
                    } else 0

                    val byteLen = if (isWide) charCount * 2 else charCount
                    if (charCount in 1..2048 && p + byteLen <= end) {
                        val str = if (isWide) {
                            String(bytes, p, byteLen, StandardCharsets.UTF_16LE)
                        } else {
                            String(bytes, p, byteLen, StandardCharsets.ISO_8859_1)
                        }.trim()
                        if (str.isNotEmpty()) result.add(str)
                    }
                    p += byteLen + (richRuns * 4) + extLen
                }
            }
            pos += 4 + recLen
        }
        return result
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val list = ArrayList<String>(256)
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        }
        var inSi = false
        val sb = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> {
                        inSi = true
                        sb.clear()
                    }
                    "t" -> if (inSi) {
                        sb.append(runCatching { parser.nextText() }.getOrDefault(""))
                    }
                }
                XmlPullParser.END_TAG -> if (parser.name == "si" && inSi) {
                    list.add(sb.toString())
                    inSi = false
                }
            }
            event = parser.next()
        }
        return list
    }

    private fun parseWorkbookSheetNames(xmlBytes: ByteArray): List<String> {
        val names = mutableListOf<String>()
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        }
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "sheet") {
                val name = parser.getAttributeValue(null, "name")
                if (!name.isNullOrBlank()) names.add(name)
            }
            event = parser.next()
        }
        return names
    }

    private fun parseWorksheetXml(
        xmlBytes: ByteArray,
        sharedStrings: List<String>,
        maxRows: Int
    ): Pair<List<List<String>>, Boolean> {
        val rows = ArrayList<List<String>>(128)
        var truncated = false
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        }

        var currentRow = mutableListOf<String>()
        var cellType = ""
        var cellRef = ""
        var cellValue = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (rows.size >= maxRows) {
                truncated = true
                break
            }
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> currentRow = mutableListOf()
                    "c" -> {
                        cellType = parser.getAttributeValue(null, "t").orEmpty()
                        cellRef = parser.getAttributeValue(null, "r").orEmpty()
                        cellValue = ""
                    }
                    "v", "t" -> {
                        cellValue = runCatching { parser.nextText() }.getOrDefault("")
                    }
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "c" -> {
                        val resolved = when (cellType) {
                            "s" -> {
                                val idx = cellValue.toIntOrNull() ?: -1
                                sharedStrings.getOrElse(idx) { "" }
                            }
                            "b" -> if (cellValue == "1") "TRUE" else "FALSE"
                            else -> cellValue
                        }
                        val colIndex = columnIndexFromRef(cellRef)
                        if (colIndex >= 0 && colIndex < 64) {
                            while (currentRow.size < colIndex) {
                                currentRow.add("")
                            }
                            currentRow.add(resolved)
                        } else {
                            currentRow.add(resolved)
                        }
                    }
                    "row" -> {
                        if (currentRow.any { it.isNotEmpty() }) {
                            rows.add(currentRow)
                        }
                    }
                }
            }
            event = parser.next()
        }
        return rows to truncated
    }

    private fun columnIndexFromRef(cellRef: String): Int {
        val letters = cellRef.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return -1
        var index = 0
        for (ch in letters) {
            index = index * 26 + (ch - 'A' + 1)
        }
        return index - 1
    }

    suspend fun parsePptx(
        context: Context,
        uri: Uri,
        maxSlides: Int = 150
    ): Result<Pair<List<SlideData>, Boolean>> = withContext(Dispatchers.IO) {
        runCatching {
            val slideXmlMap = mutableMapOf<Int, ByteArray>()
            val notesXmlMap = mutableMapOf<Int, ByteArray>()
            val relsXmlMap = mutableMapOf<Int, ByteArray>()
            val mediaMap = mutableMapOf<String, ByteArray>()
            var isEncrypted = false

            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val name = entry.name
                        if (name.equals("EncryptionInfo", ignoreCase = true) ||
                            name.equals("EncryptedPackage", ignoreCase = true)
                        ) {
                            isEncrypted = true
                            break
                        }
                        when {
                            name.matches(Regex("ppt/slides/slide\d+\.xml")) -> {
                                val num = name.substringAfter("slide").substringBefore(".xml").toIntOrNull()
                                if (num != null) slideXmlMap[num] = readBoundedBytes(zis, MAX_ZIP_ENTRY_BYTES)
                            }
                            name.matches(Regex("ppt/notesSlides/notesSlide\d+\.xml")) -> {
                                val num = name.substringAfter("notesSlide").substringBefore(".xml").toIntOrNull()
                                if (num != null) notesXmlMap[num] = readBoundedBytes(zis, MAX_ZIP_ENTRY_BYTES)
                            }
                            name.matches(Regex("ppt/slides/_rels/slide\d+\.xml\.rels")) -> {
                                val num = name.substringAfter("slide").substringBefore(".xml.rels").toIntOrNull()
                                if (num != null) relsXmlMap[num] = readBoundedBytes(zis, MAX_ZIP_ENTRY_BYTES)
                            }
                            name.startsWith("ppt/media/") -> {
                                val ext = name.substringAfterLast('.', "").lowercase()
                                if (ext in setOf("jpg", "jpeg", "png", "webp", "gif")) {
                                    val imgBytes = readBoundedBytes(zis, MAX_SLIDE_IMAGE_BYTES)
                                    if (imgBytes.size < MAX_SLIDE_IMAGE_BYTES) {
                                        mediaMap[name] = imgBytes
                                    }
                                }
                            }
                        }
                    }
                }
            } ?: throw IllegalStateException("Unable to open PPTX stream")

            if (isEncrypted) {
                throw SecurityException("This PowerPoint presentation is password-protected.")
            }
            if (slideXmlMap.isEmpty()) {
                throw IllegalArgumentException("Invalid or corrupt PPTX archive.")
            }

            val sortedNumbers = slideXmlMap.keys.sorted()
            val truncated = sortedNumbers.size > maxSlides
            val slides = sortedNumbers.take(maxSlides).map { slideNum ->
                val paragraphs = extractSlideParagraphs(slideXmlMap.getValue(slideNum))
                val notes = notesXmlMap[slideNum]?.let { extractSlideParagraphs(it).joinToString("\n") }.orEmpty()
                val relTargets = relsXmlMap[slideNum]?.let { parseSlideImageTargets(it) }.orEmpty()
                val images = relTargets.mapNotNull { target ->
                    val normalized = "ppt/" + target.removePrefix("../")
                    mediaMap[normalized]
                }.take(4)

                SlideData(
                    slideNumber = slideNum,
                    title = paragraphs.firstOrNull().orEmpty().ifBlank { "Slide $slideNum" },
                    bodyParagraphs = if (paragraphs.size > 1) paragraphs.drop(1) else emptyList(),
                    notes = notes,
                    imageBytesList = images
                )
            }

            slides to truncated
        }
    }

    private fun extractSlideParagraphs(xmlBytes: ByteArray): List<String> {
        val result = mutableListOf<String>()
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        }
        var inParagraph = false
        val sb = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "a:p" -> {
                        inParagraph = true
                        sb.clear()
                    }
                    "a:t" -> if (inParagraph) {
                        sb.append(runCatching { parser.nextText() }.getOrDefault(""))
                    }
                }
                XmlPullParser.END_TAG -> if (parser.name == "a:p" && inParagraph) {
                    val line = sb.toString().trim()
                    if (line.isNotEmpty()) result.add(line)
                    inParagraph = false
                }
            }
            event = parser.next()
        }
        return result
    }

    private fun parseSlideImageTargets(relsBytes: ByteArray): List<String> {
        val targets = mutableListOf<String>()
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(ByteArrayInputStream(relsBytes), "UTF-8")
        }
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                val type = parser.getAttributeValue(null, "Type").orEmpty()
                val target = parser.getAttributeValue(null, "Target").orEmpty()
                if (type.endsWith("/image") && target.isNotBlank()) {
                    targets.add(target)
                }
            }
            event = parser.next()
        }
        return targets
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) break
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }
}

package id.geminiscan.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Xml
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.android.gms.tasks.Tasks
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import java.util.regex.Pattern

data class ImportedDocument(val name: String, val text: String, val pages: Int, val format: String)

object DocumentReader {
    fun read(context: Context, uri: Uri, name: String): ImportedDocument {
        val ext = name.substringAfterLast('.', "").lowercase()
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("File tidak dapat dibuka.")
        require(bytes.size <= 80 * 1024 * 1024) { "Ukuran dokumen maksimal 80 MB." }
        val result = when (ext) {
            "pdf" -> readPdf(context, uri, bytes)
            "docx" -> readDocx(bytes)
            "xlsx" -> readXlsx(bytes)
            "pptx" -> readPptx(bytes)
            "txt", "md", "csv", "tsv", "log" -> String(bytes, Charsets.UTF_8)
            "rtf" -> String(bytes, Charsets.UTF_8)
                .replace(Regex("\\\\'[0-9a-fA-F]{2}"), " ")
                .replace(Regex("\\\\[a-zA-Z]+-?\\d* ?"), " ")
                .replace(Regex("[{}]"), "")
            "html", "htm" -> String(bytes, Charsets.UTF_8)
                .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
                .replace(Regex("(?s)<[^>]+>"), " ")
                .replace("&nbsp;", " ").replace("&amp;", "&")
            else -> error("Format .$ext belum didukung. Gunakan PDF, DOCX, XLSX, PPTX, TXT, CSV, TSV, RTF, atau HTML.")
        }.trim()
        require(result.isNotBlank()) { "Tidak ditemukan teks yang dapat dibaca di dokumen ini." }
        return ImportedDocument(name, result, countPages(ext, result), ext.uppercase())
    }

    private fun countPages(ext: String, text: String): Int {
        if (ext == "pdf") return Regex("(?m)^\\[HALAMAN \\d+\\]").findAll(text).count().coerceAtLeast(1)
        if (ext == "pptx") return Regex("(?m)^\\[SLIDE \\d+\\]").findAll(text).count().coerceAtLeast(1)
        return 1
    }

    private fun readPdf(context: Context, uri: Uri, bytes: ByteArray): String {
        PDFBoxResourceLoader.init(context.applicationContext)
        var extracted = ""
        var pageCount = 0
        try {
            PDDocument.load(bytes).use { doc ->
                pageCount = doc.numberOfPages
                val stripper = PDFTextStripper()
                val pages = ArrayList<String>(pageCount)
                for (page in 1..pageCount) {
                    stripper.startPage = page
                    stripper.endPage = page
                    pages.add("[HALAMAN $page]\n" + stripper.getText(doc).trim())
                }
                extracted = pages.joinToString("\n\n")
            }
        } catch (_: Exception) { }
        if (extracted.replace(Regex("\\[HALAMAN \\d+\\]"), "").trim().length >= pageCount.coerceAtLeast(1) * 20) return extracted

        // PDF hasil scan/foto: OCR setiap halaman secara berurutan, termasuk dokumen 100+ halaman.
        val fd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("PDF tidak dapat dibuka.")
        fd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                pageCount = renderer.pageCount
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                val pages = ArrayList<String>(pageCount)
                try {
                    for (index in 0 until pageCount) {
                        val page = renderer.openPage(index)
                        val scale = minOf(1.5f, 1800f / maxOf(page.width, page.height))
                        val bitmap = Bitmap.createBitmap(
                            (page.width * scale).toInt().coerceAtLeast(1),
                            (page.height * scale).toInt().coerceAtLeast(1),
                            Bitmap.Config.ARGB_8888
                        )
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        page.close()
                        val text = try {
                            Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0))).text
                        } finally { bitmap.recycle() }
                        pages.add("[HALAMAN ${index + 1}]\n$text")
                    }
                } finally { recognizer.close() }
                return pages.joinToString("\n\n")
            }
        }
    }

    private fun zipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && (entry.name.endsWith(".xml") || entry.name.endsWith(".rels"))) {
                    map[entry.name] = zip.readBytes()
                }
                zip.closeEntry()
            }
        }
        return map
    }

    private fun xmlTexts(bytes: ByteArray, wanted: Set<String>): List<String> {
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        val out = mutableListOf<String>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.substringAfter(':') in wanted) {
                val value = parser.nextText().trim()
                if (value.isNotEmpty()) out.add(value)
            }
            event = parser.eventType
            if (event != XmlPullParser.END_DOCUMENT) event = parser.next()
        }
        return out
    }

    private fun readDocx(bytes: ByteArray): String {
        val xml = zipEntries(bytes)["word/document.xml"] ?: error("Isi Word DOCX tidak ditemukan.")
        return xmlTexts(xml, setOf("t")).joinToString(" ").replace(Regex(" +"), " ")
    }

    private fun readPptx(bytes: ByteArray): String {
        val slides = zipEntries(bytes).filterKeys { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
            .toSortedMap(compareBy { it.substringAfter("slide").substringBefore(".").toIntOrNull() ?: 0 })
        require(slides.isNotEmpty()) { "Slide PowerPoint tidak ditemukan." }
        return slides.entries.mapIndexed { index, entry ->
            "[SLIDE ${index + 1}]\n" + xmlTexts(entry.value, setOf("t")).joinToString(" ")
        }.joinToString("\n\n")
    }

    private fun readXlsx(bytes: ByteArray): String {
        val entries = zipEntries(bytes)
        val shared = entries["xl/sharedStrings.xml"]?.let { xmlTexts(it, setOf("t")) } ?: emptyList()
        val sheets = entries.filterKeys { it.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }
            .toSortedMap(compareBy { it.substringAfter("sheet").substringBefore(".").toIntOrNull() ?: 0 })
        require(sheets.isNotEmpty()) { "Sheet Excel tidak ditemukan." }
        val out = StringBuilder()
        for ((file, xml) in sheets) {
            out.append("\n[LEMBAR ").append(file.substringAfter("sheet").substringBefore(".")).append("]\n")
            val parser = Xml.newPullParser()
            parser.setInput(ByteArrayInputStream(xml), "UTF-8")
            var cellType = ""
            var cellRef = ""
            var value = ""
            var row = mutableListOf<String>()
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) when (parser.name.substringAfter(':')) {
                    "c" -> { cellType = parser.getAttributeValue(null, "t") ?: ""; cellRef = parser.getAttributeValue(null, "r") ?: "" }
                    "v", "t" -> value = parser.nextText()
                    "row" -> row = mutableListOf()
                } else if (event == XmlPullParser.END_TAG) when (parser.name.substringAfter(':')) {
                    "c" -> {
                        val display = if (cellType == "s") shared.getOrNull(value.toIntOrNull() ?: -1) ?: value else value
                        if (display.isNotBlank()) row.add("$cellRef=$display")
                        value = ""; cellType = ""; cellRef = ""
                    }
                    "row" -> if (row.isNotEmpty()) out.append(row.joinToString(" | ")).append('\n')
                }
                event = parser.next()
            }
        }
        return out.toString()
    }
}

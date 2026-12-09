package id.geminiscan.ai

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PdfAnswerWriter {
    fun write(context: Context, uri: Uri, title: String, content: String) {
        val document = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 42f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(35, 32, 42)
            textSize = 10.5f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val heading = Paint(paint).apply {
            textSize = 18f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        val date = SimpleDateFormat("dd MMM yyyy HH:mm", Locale("id", "ID")).format(Date())
        val lines = mutableListOf<String>()
        lines.add(title)
        lines.add("Dibuat: $date")
        lines.add("")
        content.lines().forEach { raw ->
            val line = raw.replace(Regex("^#{1,6}\\s*"), "")
                .replace("**", "").replace("__", "").replace("~~", "")
            if (line.isBlank()) { lines.add(""); return@forEach }
            var current = ""
            line.split(Regex("\\s+")).forEach { word ->
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) > pageWidth - margin * 2 && current.isNotEmpty()) {
                    lines.add(current); current = word
                } else current = candidate
            }
            if (current.isNotEmpty()) lines.add(current)
        }
        var pageNumber = 0
        var index = 0
        while (index < lines.size) {
            pageNumber++
            val page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            val canvas = page.canvas
            var y = 52f
            while (index < lines.size && y < pageHeight - 48f) {
                val line = lines[index]
                if (index == 0) canvas.drawText(line.take(80), margin, y, heading)
                else canvas.drawText(line.take(130), margin, y, paint)
                y += if (index == 0) 30f else 16f
                index++
            }
            canvas.drawText("Halaman $pageNumber", pageWidth - 100f, pageHeight - 24f, paint)
            document.finishPage(page)
        }
        try {
            context.contentResolver.openOutputStream(uri, "w")?.use { document.writeTo(it) }
                ?: error("Tidak dapat menyimpan file PDF.")
        } finally { document.close() }
    }
}

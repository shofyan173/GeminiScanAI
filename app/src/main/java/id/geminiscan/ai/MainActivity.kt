package id.geminiscan.ai

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Gravity
import android.text.Layout
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import io.noties.markwon.Markwon
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private var imageUri: Uri? = null
    private var imageBytes: ByteArray? = null
    private var documentText: String? = null
    private var documentName: String = ""
    private lateinit var status: TextView
    private lateinit var answer: TextView
    private lateinit var markdown: Markwon
    private lateinit var question: EditText
    private lateinit var imagePreview: ImageView
    private lateinit var documentInfo: TextView
    private lateinit var exportPdfButton: Button
    private val models = listOf(
        "Gemini 3.5 Flash (dialihkan Google)" to "gemini-3.5-flash",
        "Gemini 3.5 Flash-Lite" to "gemini-3.5-flash-lite",
        "Gemini 3.6 Flash" to "gemini-3.6-flash",
        "Gemini 3.8 Flash" to "gemini-3.8-flash",
        "Gemini 4 Hydrogen" to "gemini-4-hydrogen"
    )

    private val gallery = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadImage(uri)
    }
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok && imageUri != null) loadImage(imageUri!!)
        else setStatus("Foto tidak diambil.")
    }
    private val documentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importDocument(uri)
    }
    private var pendingPdfText = ""
    private val pdfCreator = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            val textToSave = pendingPdfText
            executor.execute {
                try {
                    PdfAnswerWriter.write(this, uri, "Jawaban GeminiScanAI", textToSave)
                    setStatus("PDF jawaban berhasil disimpan.")
                } catch (e: Exception) { setStatus("Gagal membuat PDF: ${e.message}") }
            }
        }
    }

    private fun prefs() = EncryptedSharedPreferences.create(
        this, "secure_settings",
        MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
    }

    private fun buildUi() {
        markdown = Markwon.create(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 18, 22, 18)
            setBackgroundColor(0xFFF8F6FC.toInt())
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply {
            text = "GeminiScanAI"
            textSize = 28f; setTextColor(0xFF33264A.toInt()); gravity = Gravity.CENTER
            setPadding(0, 14, 0, 4)
        }
        val subtitle = TextView(this).apply {
            text = "Foto soal, dapatkan jawaban dan penjelasan dari AI"
            textSize = 14f; gravity = Gravity.CENTER; setTextColor(0xFF625B71.toInt())
            setPadding(0, 0, 0, 18)
        }
        content.addView(title); content.addView(subtitle)
        val settings = Button(this).apply { text = "Pengaturan API Gemini"; setOnClickListener { showSettings() } }
        content.addView(settings, matchWrap())
        question = EditText(this).apply {
            hint = "Ketik pertanyaan di sini… (bisa tanpa foto)"
            minLines = 3; maxLines = 5; gravity = Gravity.TOP or Gravity.START
            setPadding(14, 14, 14, 14); textSize = 16f
            setTextColor(0xFF25212B.toInt())
            setHintTextColor(0xFF77717F.toInt())
            highlightColor = 0xFFB9A6E8.toInt()
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        content.addView(question, matchWrap().apply { topMargin = 8; bottomMargin = 10 })
        imagePreview = ImageView(this).apply {
            adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFFEAE5F2.toInt()); visibility = View.GONE
        }
        content.addView(imagePreview, LinearLayout.LayoutParams(-1, 190).apply { bottomMargin = 8 })
        val photoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        photoRow.addView(Button(this).apply { text = "Buka Kamera"; setOnClickListener { openCamera() } }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = 6 })
        photoRow.addView(Button(this).apply { text = "Galeri"; setOnClickListener { gallery.launch("image/*") } }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = 6 })
        content.addView(photoRow)
        val importDoc = Button(this).apply {
            text = "Impor Dokumen (PDF / Word / Excel / PPT)"
            setOnClickListener { documentPicker.launch(arrayOf(
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "text/plain", "text/csv", "text/tab-separated-values",
                "application/rtf", "text/rtf", "text/html", "application/xhtml+xml",
                "application/msword", "application/vnd.ms-excel",
                "application/vnd.ms-powerpoint", "*/*"
            )) }
        }
        content.addView(importDoc, matchWrap())
        documentInfo = TextView(this).apply {
            text = "Belum ada dokumen dipilih."
            textSize = 12f; setTextColor(0xFF625B71.toInt()); setPadding(4, 6, 4, 8)
        }
        content.addView(documentInfo, matchWrap())
        val solve = Button(this).apply {
            text = "Pindai & Jawab"
            setOnClickListener { solveQuestion() }
        }
        content.addView(solve, matchWrap())
        status = TextView(this).apply { text = "Siap. Masukkan API key di Pengaturan."; textSize = 13f; setPadding(0, 12, 0, 8) }
        content.addView(status)
        answer = TextView(this).apply {
            text = "Jawaban akan muncul di sini."
            textSize = 16f; setTextColor(0xFF25212B.toInt()); setPadding(16, 16, 16, 16)
            setLineSpacing(7f, 1.12f)
            setHorizontallyScrolling(false)
            setTextIsSelectable(true)
            breakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY
            hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NORMAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        content.addView(answer, matchWrap())
        exportPdfButton = Button(this).apply {
            text = "Unduh Jawaban sebagai PDF"
            setOnClickListener { exportAnswerPdf() }
        }
        content.addView(exportPdfButton, matchWrap())
        val history = Button(this).apply { text = "Hapus jawaban"; setOnClickListener {
            answer.text = ""; imageBytes = null; imagePreview.setImageDrawable(null)
            imagePreview.visibility = View.GONE; question.text.clear()
            documentText = null; documentName = ""; documentInfo.text = "Belum ada dokumen dipilih."
            setStatus("Siap menerima pertanyaan.")
        } }
        content.addView(history, matchWrap())
        scroll.addView(content); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun settingsModelPosition(): Int {
        val selected = prefs().getString("model", models[0].second)
        return models.indexOfFirst { it.second == selected }.coerceAtLeast(0)
    }
    private fun setStatus(message: String) { runOnUiThread { status.text = message } }

    private fun openCamera() {
        try {
            val dir = File(cacheDir, "images").apply { mkdirs() }
            val file = File.createTempFile("scan_", ".jpg", dir)
            imageUri = FileProvider.getUriForFile(this, "${packageName}.provider", file)
            camera.launch(imageUri)
        } catch (e: Exception) { setStatus("Kamera tidak dapat dibuka: ${e.message}") }
    }

    private fun importDocument(uri: Uri) {
        try {
            val name = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else null
            } ?: "Dokumen"
            documentInfo.text = "Membaca: $name ..."
            setStatus("Membaca dokumen. Untuk PDF hasil scan, OCR akan dijalankan per halaman.")
            executor.execute {
                try {
                    val imported = DocumentReader.read(this, uri, name)
                    documentText = imported.text
                    documentName = imported.name
                    runOnUiThread {
                        val detail = when (imported.format) {
                            "PDF" -> "${imported.pages} halaman"
                            "PPTX" -> "${imported.pages} slide"
                            else -> "${imported.text.length} karakter"
                        }
                        documentInfo.text = "Dokumen: ${imported.name} • ${imported.format} • $detail"
                        setStatus("Dokumen berhasil dibaca. Ketik pertanyaan, atau langsung tekan Pindai & Jawab.")
                    }
                } catch (e: Exception) {
                    documentText = null
                    runOnUiThread {
                        documentInfo.text = "Dokumen gagal dibaca."
                        setStatus("Gagal membaca dokumen: ${e.message}")
                    }
                }
            }
        } catch (e: Exception) { setStatus("Tidak dapat membuka dokumen: ${e.message}") }
    }

    private fun exportAnswerPdf() {
        val text = answer.text?.toString().orEmpty()
        if (text.isBlank() || text == "Jawaban akan muncul di sini.") {
            Toast.makeText(this, "Belum ada jawaban untuk diekspor.", Toast.LENGTH_SHORT).show()
            return
        }
        pendingPdfText = text
        val base = if (documentName.isNotBlank()) documentName.substringBeforeLast('.', documentName) else "Jawaban-GeminiScanAI"
        val safe = base.replace(Regex("[^A-Za-z0-9_-]"), "_").take(45)
        pdfCreator.launch("Jawaban-$safe.pdf")
    }

    private fun loadImage(uri: Uri) {
        try {
            contentResolver.openInputStream(uri).use { input ->
                val bitmap = BitmapFactory.decodeStream(input) ?: error("Format gambar tidak terbaca")
                val scaled = if (bitmap.width > 1800 || bitmap.height > 1800) {
                    val ratio = minOf(1800f / bitmap.width, 1800f / bitmap.height)
                    android.graphics.Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true)
                } else bitmap
                val out = ByteArrayOutputStream()
                scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                imageBytes = out.toByteArray()
                imagePreview.setImageBitmap(scaled)
                imagePreview.visibility = View.VISIBLE
                setStatus("Gambar siap dianalisis. Kamu juga bisa menambahkan pertanyaan.")
            }
        } catch (e: Exception) { setStatus("Gagal membaca gambar: ${e.message}") }
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 4) }
        val keyInput = EditText(this).apply {
            hint = "Masukkan Gemini API key"; inputType = 129
            setTextColor(0xFF25212B.toInt())
            setHintTextColor(0xFF77717F.toInt())
            setText(prefs().getString("api_key", "") ?: "")
        }
        box.addView(TextView(this).apply { text = "API KEY GEMINI"; textSize = 12f; setTextColor(0xFF625B71.toInt()) }, matchWrap())
        box.addView(keyInput, matchWrap())
        box.addView(TextView(this).apply { text = "MODEL / ENGINE AI"; textSize = 12f; setTextColor(0xFF625B71.toInt()); setPadding(0, 16, 0, 4) }, matchWrap())
        val settingsModel = Spinner(this)
        settingsModel.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, models.map { it.first }).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val selectedModel = prefs().getString("model", models[0].second)
        settingsModel.setSelection(models.indexOfFirst { it.second == selectedModel }.coerceAtLeast(0))
        box.addView(settingsModel, matchWrap())
        val show = CheckBox(this).apply { text = "Tampilkan API key" }
        show.setOnCheckedChangeListener { _, checked ->
            keyInput.inputType = if (checked) 1 else 129
            keyInput.setSelection(keyInput.text.length)
        }
        box.addView(show)
        AlertDialog.Builder(this).setTitle("Pengaturan Gemini API").setMessage("API key disimpan terenkripsi di perangkat ini.")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val key = keyInput.text.toString().trim()
                if (key.isNotEmpty()) prefs().edit().putString("api_key", key).apply()
                prefs().edit().putString("model", models[settingsModel.selectedItemPosition].second).apply()
                Toast.makeText(this, "Pengaturan disimpan.", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Tes koneksi") { _, _ ->
                val key = keyInput.text.toString().trim()
                if (key.isEmpty()) Toast.makeText(this, "Masukkan API key terlebih dahulu.", Toast.LENGTH_LONG).show()
                else testConnection(key)
            }.setNegativeButton("Batal", null).show()
    }

    private fun testConnection(key: String) {
        setStatus("Memeriksa API key dan model...")
        executor.execute {
            try {
                val model = models[settingsModelPosition()].second
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 20000; readTimeout = 30000
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { it.write("""{"contents":[{"parts":[{"text":"Balas hanya: OK"}]}]}""".toByteArray()) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream.bufferedReader().use { it.readText() }
                if (code in 200..299) setStatus("Koneksi berhasil. Model dapat digunakan.")
                else setStatus("Tes gagal ($code): " + extractError(body))
                conn.disconnect()
            } catch (e: Exception) { setStatus("Tes koneksi gagal: ${e.message}") }
        }
    }

    private fun solveQuestion() {
        val key = prefs().getString("api_key", null)
        if (key.isNullOrBlank()) { showSettings(); Toast.makeText(this, "Masukkan API key Gemini.", Toast.LENGTH_LONG).show(); return }
        val image = imageBytes
        val doc = documentText
        val extra = question.text.toString().trim()
        if (image == null && doc.isNullOrBlank() && extra.isBlank()) {
            Toast.makeText(this, "Ketik pertanyaan atau pilih foto terlebih dahulu.", Toast.LENGTH_LONG).show()
            question.requestFocus()
            return
        }
        val model = models[settingsModelPosition()].second
        setStatus("Gemini sedang membaca dan mengerjakan soal...")
        answer.text = if (doc.isNullOrBlank()) "Sedang menganalisis..." else "Sedang membaca dan menganalisis dokumen..."
        executor.execute {
            try {
                val text = if (!doc.isNullOrBlank()) {
                    val chunks = splitDocument(doc, 16000)
                    val summaries = mutableListOf<String>()
                    for ((index, chunk) in chunks.withIndex()) {
                        setStatus("Menganalisis dokumen: bagian ${index + 1} dari ${chunks.size}...")
                        val partPrompt = """Kamu adalah asisten analisis dokumen. Baca bagian ${index + 1}/${chunks.size} dari dokumen '$documentName'. Buat catatan terstruktur yang padat tetapi jangan hilangkan fakta, nama, tanggal, angka, rumus, definisi, kesimpulan, data tabel, dan hubungan antarbagian yang penting. Pertahankan judul/subjudul dan urutan topik. Jika ada bagian tabel, ubah menjadi daftar berlabel. Jangan menambahkan fakta dari luar dokumen. Batasi catatan sekitar 700 kata.\n\nISI DOKUMEN:\n$chunk"""
                        summaries.add(requestGeminiText(key, model, partPrompt))
                    }
                    setStatus("Menggabungkan seluruh bagian dan menyusun jawaban akhir...")
                    val combined = summaries.mapIndexed { i, value -> "[CATATAN BAGIAN ${i + 1}]\n$value" }.joinToString("\n\n")
                    val finalPrompt = """Kamu adalah asisten ahli yang harus menjawab berdasarkan seluruh isi dokumen yang sudah dianalisis. Dokumen: '$documentName'. Jawab dalam Bahasa Indonesia, akurat, lengkap, dan mudah dibaca. Gunakan judul, subjudul, paragraf singkat, dan daftar. Hindari tabel lebar. Jika pengguna meminta rangkuman, rangkum semua bagian. Jika pengguna bertanya, jawab dengan menggabungkan informasi relevan dari seluruh dokumen. Jangan mengarang; sebutkan jika informasi tidak tersedia. Jika ada angka/tanggal/nama, pertahankan ketepatannya.\n\nPERTANYAAN / INSTRUKSI PENGGUNA: ${extra.ifBlank { "Buat rangkuman menyeluruh dari seluruh dokumen, jelaskan pokok-pokok penting, data utama, kesimpulan, dan hal yang perlu diperhatikan." }}\n\nCATATAN SELURUH BAGIAN DOKUMEN:\n$combined"""
                    requestGeminiText(key, model, finalPrompt)
                } else {
                    val prompt = """Kamu adalah tutor pendidikan yang teliti. Jawab pertanyaan pengguna dalam Bahasa Indonesia. Jika ada gambar, baca soal dari gambar, termasuk teks, angka, tabel, dan diagram. Jika tidak ada gambar, jawab langsung berdasarkan teks pertanyaan. Berikan penjelasan yang akurat dan mudah dipahami. Gunakan judul pendek, paragraf singkat, dan daftar bernomor untuk langkah pengerjaan. Pisahkan jawaban akhir. Jangan gunakan tabel lebar; gunakan daftar agar nyaman dibaca di layar ponsel. Untuk matematika, tulis rumus dengan teks biasa yang jelas. Jika informasi kurang, tanyakan dengan jelas dan jangan mengarang. Pertanyaan pengguna: ${extra.ifBlank { "Tolong analisis dan jawab soal pada gambar." }}"""
                    requestGeminiText(key, model, prompt, image)
                }
                runOnUiThread {
                    markdown.setMarkdown(answer, normalizeMarkdownTables(text))
                    status.text = "Selesai. Model: ${models[settingsModelPosition()].first}"
                    if (text.length > 6500) {
                        Toast.makeText(this, "Jawaban panjang. Pilih lokasi untuk menyimpan PDF.", Toast.LENGTH_LONG).show()
                        exportAnswerPdf()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Terjadi kesalahan"; markdown.setMarkdown(answer, "**Terjadi kesalahan**\n\n${e.message ?: "Permintaan gagal."}") }
            }
        }
    }


    private fun splitDocument(text: String, maxChars: Int): List<String> {
        val chunks = mutableListOf<String>()
        var remaining = text.trim()
        while (remaining.isNotEmpty()) {
            if (remaining.length <= maxChars) {
                chunks.add(remaining); break
            }
            var cut = remaining.lastIndexOf("\n\n", maxChars)
            if (cut < maxChars / 2) cut = remaining.lastIndexOf('\n', maxChars)
            if (cut < maxChars / 2) cut = maxChars
            chunks.add(remaining.substring(0, cut).trim())
            remaining = remaining.substring(cut).trim()
        }
        return chunks
    }

    private fun requestGeminiText(key: String, model: String, prompt: String, image: ByteArray? = null): String {
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (image != null) parts.put(JSONObject().put("inline_data", JSONObject()
            .put("mime_type", "image/jpeg")
            .put("data", android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP))))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", JSONObject().put("temperature", 0.2).put("maxOutputTokens", 8192))
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 30000; readTimeout = 180000
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream.bufferedReader().use { it.readText() }
            if (code !in 200..299) throw Exception("HTTP $code: ${extractError(raw)}")
            val partsOut = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
            val answerText = partsOut?.let { p -> (0 until p.length()).mapNotNull { i ->
                p.optJSONObject(i)?.optString("text")?.takeIf { it.isNotBlank() }
            }.joinToString("\\n\\n") }?.takeIf { it.isNotBlank() }
            return answerText ?: "Gemini tidak mengembalikan jawaban teks."
        } finally { conn.disconnect() }
    }

    // Ubah tabel Markdown menjadi daftar agar seluruh kolom terbaca pada layar HP.
    private fun normalizeMarkdownTables(input: String): String {
        val lines = input.lines()
        val output = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            if (lines[i].trim().startsWith("|") && i + 1 < lines.size &&
                lines[i + 1].contains("---")) {
                val headers = lines[i].trim().trim('|').split('|').map { it.trim() }
                i += 2
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    val cells = lines[i].trim().trim('|').split('|').map { it.trim() }
                    output.add("**${cells.firstOrNull().orEmpty().ifBlank { "Data" }}**")
                    for (column in 1 until minOf(headers.size, cells.size)) {
                        if (cells[column].isNotBlank()) output.add("- **${headers[column]}:** ${cells[column]}")
                    }
                    output.add("")
                    i++
                }
            } else {
                output.add(lines[i])
                i++
            }
        }
        return output.joinToString("\n")
    }

    private fun extractError(body: String): String = try {
        JSONObject(body).optJSONObject("error")?.optString("message") ?: body.take(500)
    } catch (_: Exception) { body.take(500) }

    override fun onDestroy() { executor.shutdown(); super.onDestroy() }
}

package id.geminiscan.ai

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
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
    private lateinit var status: TextView
    private lateinit var answer: TextView
    private lateinit var markdown: Markwon
    private lateinit var question: EditText
    private lateinit var modelSpinner: Spinner
    private lateinit var imagePreview: ImageView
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
        imagePreview = ImageView(this).apply {
            adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFFEAE5F2.toInt())
        }
        content.addView(imagePreview, LinearLayout.LayoutParams(-1, 210).apply { topMargin = 12; bottomMargin = 8 })
        val photoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        photoRow.addView(Button(this).apply { text = "Buka Kamera"; setOnClickListener { openCamera() } }, LinearLayout.LayoutParams(0, -2, 1f))
        photoRow.addView(Button(this).apply { text = "Galeri"; setOnClickListener { gallery.launch("image/*") } }, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(photoRow)
        question = EditText(this).apply {
            hint = "Tambahkan pertanyaan (opsional), misalnya: jelaskan langkahnya"
            minLines = 2; gravity = Gravity.TOP; setPadding(12, 12, 12, 12)
        }
        content.addView(question, matchWrap().apply { topMargin = 12 })
        modelSpinner = Spinner(this)
        modelSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, models.map { it.first })
        val savedModel = prefs().getString("model", models[0].second)
        modelSpinner.setSelection(models.indexOfFirst { it.second == savedModel }.coerceAtLeast(0))
        content.addView(modelSpinner, matchWrap())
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
        val history = Button(this).apply { text = "Hapus jawaban"; setOnClickListener { answer.text = ""; imageBytes = null; imagePreview.setImageDrawable(null) } }
        content.addView(history, matchWrap())
        scroll.addView(content); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun setStatus(message: String) { runOnUiThread { status.text = message } }

    private fun openCamera() {
        try {
            val dir = File(cacheDir, "images").apply { mkdirs() }
            val file = File.createTempFile("scan_", ".jpg", dir)
            imageUri = FileProvider.getUriForFile(this, "${packageName}.provider", file)
            camera.launch(imageUri)
        } catch (e: Exception) { setStatus("Kamera tidak dapat dibuka: ${e.message}") }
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
                setStatus("Gambar siap dipindai.")
            }
        } catch (e: Exception) { setStatus("Gagal membaca gambar: ${e.message}") }
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 4) }
        val keyInput = EditText(this).apply {
            hint = "Masukkan Gemini API key"; inputType = 129
            setText(prefs().getString("api_key", "") ?: "")
        }
        box.addView(keyInput, matchWrap())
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
                prefs().edit().putString("model", models[modelSpinner.selectedItemPosition].second).apply()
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
                val model = models[modelSpinner.selectedItemPosition].second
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
        if (image == null) { Toast.makeText(this, "Ambil foto atau pilih gambar soal dahulu.", Toast.LENGTH_LONG).show(); return }
        val model = models[modelSpinner.selectedItemPosition].second
        prefs().edit().putString("model", model).apply()
        val extra = question.text.toString().trim()
        setStatus("Gemini sedang membaca dan mengerjakan soal...")
        answer.text = "Sedang menganalisis gambar..."
        executor.execute {
            try {
                val prompt = """Kamu adalah tutor pendidikan yang teliti. Baca soal dari gambar, termasuk teks, angka, tabel, dan diagram. Jawab dalam Bahasa Indonesia dengan format Markdown yang rapi dan mudah dibaca. Gunakan judul pendek dengan **tebal**, paragraf singkat, daftar bernomor untuk langkah pengerjaan, dan pisahkan jawaban akhir pada bagian tersendiri. Jangan menulis seluruh jawaban dalam satu paragraf. Hindari tabel kecuali benar-benar diperlukan. Jangan gunakan blok LaTeX atau simbol Markdown yang tidak perlu. Untuk matematika, tulis rumus dalam teks biasa yang jelas, misalnya x = (10 + 2) / 3. Jangan mengulang soal terlalu panjang. Susunan jawaban: **Soal yang terbaca**, **Jawaban**, **Pembahasan langkah demi langkah**, dan **Kesimpulan** bila sesuai. Jika gambar tidak jelas atau informasi soal terpotong, jelaskan bagian yang perlu dikirim ulang dan jangan mengarang. Pertanyaan tambahan pengguna: $extra"""
                val parts = JSONArray()
                    .put(JSONObject().put("text", prompt))
                    .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP))))
                val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                    .put("generationConfig", JSONObject().put("temperature", 0.2).put("maxOutputTokens", 8192))
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 30000; readTimeout = 120000
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val raw = stream.bufferedReader().use { it.readText() }
                if (code !in 200..299) throw Exception("HTTP $code: ${extractError(raw)}")
                val json = JSONObject(raw)
                val text = json.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")?.let { parts ->
                        (0 until parts.length()).mapNotNull { i -> parts.optJSONObject(i)?.optString("text")?.takeIf { it.isNotBlank() } }.joinToString("\n\n")
                    }?.takeIf { it.isNotBlank() }
                    ?: "Gemini tidak mengembalikan jawaban teks."
                runOnUiThread { markdown.setMarkdown(answer, normalizeMarkdownTables(text)); status.text = "Selesai. Model: ${models[modelSpinner.selectedItemPosition].first}" }
                conn.disconnect()
            } catch (e: Exception) {
                runOnUiThread { status.text = "Terjadi kesalahan"; markdown.setMarkdown(answer, "**Terjadi kesalahan**\n\n${e.message ?: "Permintaan gagal."}") }
            }
        }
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

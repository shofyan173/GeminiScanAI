package id.geminiscan.ai

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.core.content.FileProvider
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
    private lateinit var providerSpinner: Spinner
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

    // Penyimpanan biasa sesuai permintaan pengguna; tanpa enkripsi.
    private fun prefs() = getSharedPreferences("ai_settings", MODE_PRIVATE)
    private fun migrateLegacyKeyIfPresent() {
        try {
            val master = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            val legacy = EncryptedSharedPreferences.create(
                this, "secure_settings", master,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            val oldKey = legacy.getString("api_key", null)
            val oldModel = legacy.getString("model", null)
            val edit = prefs().edit()
            if (prefs().getString("api_key", null).isNullOrBlank() && !oldKey.isNullOrBlank()) edit.putString("api_key", oldKey)
            if (prefs().getString("model", null).isNullOrBlank() && !oldModel.isNullOrBlank()) edit.putString("model", oldModel)
            edit.apply()
        } catch (_: Exception) {
            // Fresh installs or unavailable legacy encrypted preferences: continue with normal local storage.
        }
    }
    private val openAiModels = listOf(
        "GPT-4.1 mini" to "gpt-4.1-mini",
        "GPT-4.1" to "gpt-4.1",
        "GPT-4o mini" to "gpt-4o-mini"
    )
    private fun activeProvider() = prefs().getString("provider", "gemini") ?: "gemini"
    private fun activeModels() = if (activeProvider() == "openai") openAiModels else models
    private fun selectedModel() = activeModels().getOrNull(modelSpinner.selectedItemPosition)?.second ?: activeModels().first().second

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        migrateLegacyKeyIfPresent()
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
        providerSpinner = Spinner(this)
        providerSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Gemini", "OpenAI (ChatGPT)"))
        providerSpinner.setSelection(if (activeProvider() == "openai") 1 else 0)
        providerSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val provider = if (position == 1) "openai" else "gemini"
                prefs().edit().putString("provider", provider).apply()
                if (::modelSpinner.isInitialized) {
                    val list = if (provider == "openai") openAiModels else models
                    modelSpinner.adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, list.map { it.first })
                    val saved = prefs().getString(if (provider == "openai") "openai_model" else "model", list.first().second)
                    modelSpinner.setSelection(list.indexOfFirst { it.second == saved }.coerceAtLeast(0))
                }
            }
        }
        content.addView(TextView(this).apply { text = "Pilih AI"; textSize = 13f; setPadding(0, 8, 0, 2) })
        content.addView(providerSpinner, matchWrap())
        modelSpinner = Spinner(this)
        val initialModels = activeModels()
        modelSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, initialModels.map { it.first })
        val savedModel = prefs().getString(if (activeProvider()=="openai") "openai_model" else "model", initialModels[0].second)
        modelSpinner.setSelection(initialModels.indexOfFirst { it.second == savedModel }.coerceAtLeast(0))
        modelSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val key = if (activeProvider()=="openai") "openai_model" else "model"
                prefs().edit().putString(key, selectedModel()).apply()
            }
        }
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
        val geminiInput = EditText(this).apply {
            hint = "Gemini API key"; inputType = 129
            setText(prefs().getString("api_key", "") ?: "")
        }
        box.addView(TextView(this).apply { text = "Gemini API Key" })
        box.addView(geminiInput, matchWrap())
        val openAiInput = EditText(this).apply {
            hint = "OpenAI API key"; inputType = 129
            setText(prefs().getString("openai_api_key", "") ?: "")
        }
        box.addView(TextView(this).apply { text = "OpenAI API Key" })
        box.addView(openAiInput, matchWrap())
        val show = CheckBox(this).apply { text = "Tampilkan API key" }
        show.setOnCheckedChangeListener { _, checked ->
            val type = if (checked) 1 else 129
            geminiInput.inputType = type; openAiInput.inputType = type
            geminiInput.setSelection(geminiInput.text.length); openAiInput.setSelection(openAiInput.text.length)
        }
        box.addView(show)
        AlertDialog.Builder(this).setTitle("Pengaturan Multi-AI")
            .setMessage("Masukkan API key milik Anda. Key disimpan lokal biasa di perangkat ini (tanpa enkripsi).")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                prefs().edit()
                    .putString("api_key", geminiInput.text.toString().trim())
                    .putString("openai_api_key", openAiInput.text.toString().trim())
                    .putString(if (activeProvider()=="openai") "openai_model" else "model", selectedModel())
                    .apply()
                Toast.makeText(this, "Pengaturan Multi-AI disimpan.", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Tes koneksi") { _, _ ->
                val key = if (activeProvider()=="openai") openAiInput.text.toString().trim() else geminiInput.text.toString().trim()
                if (key.isEmpty()) Toast.makeText(this, "Masukkan API key untuk AI yang dipilih.", Toast.LENGTH_LONG).show()
                else {
                    prefs().edit().putString(if (activeProvider()=="openai") "openai_api_key" else "api_key", key).apply()
                    testConnection(key)
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun testConnection(key: String) {
        setStatus("Memeriksa koneksi ${activeProvider()}...")
        executor.execute {
            var conn: HttpURLConnection? = null
            try {
                val provider = activeProvider()
                val model = selectedModel()
                val body: JSONObject
                val url: URL
                if (provider == "openai") {
                    url = URL("https://api.openai.com/v1/responses")
                    body = JSONObject().put("model", model).put("input", "Balas hanya: OK").put("max_output_tokens", 32)
                } else {
                    url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "Balas hanya: OK")))))
                }
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 20000; readTimeout = 30000
                    setRequestProperty("Content-Type", "application/json")
                    if (provider == "openai") setRequestProperty("Authorization", "Bearer $key")
                    else setRequestProperty("x-goog-api-key", key)
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val raw = stream.bufferedReader().use { it.readText() }
                if (code in 200..299) setStatus("Koneksi ${if(provider=="openai") "OpenAI" else "Gemini"} berhasil. Model dapat digunakan.")
                else setStatus("Tes gagal ($code): " + extractError(raw))
            } catch (e: Exception) { setStatus("Tes koneksi gagal: ${e.message}") }
            finally { conn?.disconnect() }
        }
    }

    private fun solveQuestion() {
        val provider = activeProvider()
        val key = prefs().getString(if (provider=="openai") "openai_api_key" else "api_key", null)
        if (key.isNullOrBlank()) { showSettings(); Toast.makeText(this, "Masukkan API key ${if(provider=="openai") "OpenAI" else "Gemini"} terlebih dahulu.", Toast.LENGTH_LONG).show(); return }
        val image = imageBytes
        if (image == null) { Toast.makeText(this, "Ambil foto atau pilih gambar soal dahulu.", Toast.LENGTH_LONG).show(); return }
        val model = selectedModel()
        prefs().edit().putString(if(provider=="openai") "openai_model" else "model", model).apply()
        val extra = question.text.toString().trim()
        setStatus("${if(provider=="openai") "OpenAI" else "Gemini"} sedang membaca dan mengerjakan soal...")
        answer.text = "Sedang menganalisis gambar..."
        executor.execute {
            try {
                val prompt = """Kamu adalah tutor pendidikan yang teliti. Baca soal dari gambar, termasuk teks, angka, tabel, dan diagram. Jawab dalam Bahasa Indonesia dengan format Markdown yang rapi dan mudah dibaca. Gunakan judul pendek dengan **tebal**, paragraf singkat, daftar bernomor untuk langkah pengerjaan, dan pisahkan jawaban akhir pada bagian tersendiri. Jangan menulis seluruh jawaban dalam satu paragraf. Hindari tabel kecuali benar-benar diperlukan. Jangan gunakan blok LaTeX atau simbol Markdown yang tidak perlu. Untuk matematika, tulis rumus dalam teks biasa yang jelas, misalnya x = (10 + 2) / 3. Jangan mengulang soal terlalu panjang. Susunan jawaban: **Soal yang terbaca**, **Jawaban**, **Pembahasan langkah demi langkah**, dan **Kesimpulan** bila sesuai. Jika gambar tidak jelas atau informasi soal terpotong, jelaskan bagian yang perlu dikirim ulang dan jangan mengarang. Pertanyaan tambahan pengguna: $extra"""
                val parts = JSONArray()
                    .put(JSONObject().put("text", prompt))
                    .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP))))
                val imageBase64 = android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP)
                val body: JSONObject
                val url: URL
                if (provider == "openai") {
                    val content = JSONArray()
                        .put(JSONObject().put("type", "input_text").put("text", prompt))
                        .put(JSONObject().put("type", "input_image").put("image_url", "data:image/jpeg;base64,$imageBase64"))
                    body = JSONObject().put("model", model)
                        .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
                        .put("max_output_tokens", 8192)
                    url = URL("https://api.openai.com/v1/responses")
                } else {
                    body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                        .put("generationConfig", JSONObject().put("temperature", 0.2).put("maxOutputTokens", 8192))
                    url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                }
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 30000; readTimeout = 120000
                    setRequestProperty("Content-Type", "application/json")
                    if (provider == "openai") setRequestProperty("Authorization", "Bearer $key")
                    else setRequestProperty("x-goog-api-key", key)
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val raw = stream.bufferedReader().use { it.readText() }
                if (code !in 200..299) throw Exception("HTTP $code: ${extractError(raw)}")
                val json = JSONObject(raw)
                val text = if (provider == "openai") {
                    json.optString("output_text").takeIf { it.isNotBlank() } ?: run {
                        val output = json.optJSONArray("output")
                        (0 until (output?.length() ?: 0)).flatMap { i ->
                            val content = output?.optJSONObject(i)?.optJSONArray("content")
                            (0 until (content?.length() ?: 0)).mapNotNull { j ->
                                content?.optJSONObject(j)?.takeIf { it.optString("type") == "output_text" }?.optString("text")
                            }
                        }.filter { it.isNotBlank() }.joinToString("\n\n")
                    }
                } else {
                    json.optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")?.let { responseParts ->
                            (0 until responseParts.length()).mapNotNull { i -> responseParts.optJSONObject(i)?.optString("text")?.takeIf { it.isNotBlank() } }.joinToString("\n\n")
                        } ?: ""
                }
                val finalText = text.takeIf { it.isNotBlank() } ?: "AI tidak mengembalikan jawaban teks."
                runOnUiThread { markdown.setMarkdown(answer, finalText); status.text = "Selesai. AI: ${if(provider=="openai") "OpenAI" else "Gemini"} — $model" }
                conn.disconnect()
            } catch (e: Exception) {
                runOnUiThread { status.text = "Terjadi kesalahan"; markdown.setMarkdown(answer, "**Terjadi kesalahan**\n\n${e.message ?: "Permintaan gagal."}") }
            }
        }
    }

    private fun extractError(body: String): String = try {
        JSONObject(body).optJSONObject("error")?.optString("message") ?: body.take(500)
    } catch (_: Exception) { body.take(500) }

    override fun onDestroy() { executor.shutdown(); super.onDestroy() }
}

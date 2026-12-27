package com.example.mustanadati

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class MainActivity : FlutterActivity() {
    private var pendingResult: MethodChannel.Result? = null
    private var pendingRequestCode: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
            android.view.WindowManager.LayoutParams.FLAG_SECURE
        )
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL).setMethodCallHandler { call, result ->
            try {
                when (call.method) {
                    "hasPassword" -> result.success(preferences().contains(KEY_PASSWORD_HASH))
                    "setPassword" -> result.success(setPassword(call.argument<String>("password").orEmpty()))
                    "verifyPassword" -> result.success(verifyPassword(call.argument<String>("password").orEmpty()))
                    "loadRecords" -> result.success(readRecords())
                    "saveRecords" -> {
                        saveRecords(call.argument<List<*>>("records") ?: emptyList<Any>())
                        result.success(null)
                    }
                    "pickPdf" -> launchPicker(result, REQUEST_PDF, "application/pdf", false)
                    "createBackup" -> launchPicker(result, REQUEST_BACKUP, "application/zip", true)
                    "restoreBackup" -> launchPicker(result, REQUEST_RESTORE, "application/zip", false)
                    "openPdf" -> {
                        openPdf(
                            call.argument<String>("pdfName"),
                            call.argument<String>("title")
                        )
                        result.success(null)
                    }
                    "deletePdf" -> {
                        deletePdf(call.argument<String>("pdfName"))
                        result.success(null)
                    }
                    else -> result.notImplemented()
                }
            } catch (error: Exception) {
                result.error("LOCAL_OPERATION_FAILED", error.message ?: "تعذر إكمال العملية.", null)
            }
        }
    }

    private fun launchPicker(
        result: MethodChannel.Result,
        requestCode: Int,
        mimeType: String,
        create: Boolean
    ) {
        check(pendingResult == null) { "هناك عملية ملفات أخرى قيد التنفيذ." }
        pendingResult = result
        pendingRequestCode = requestCode
        val intent = Intent(
            if (create) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT
        ).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            if (create) putExtra(Intent.EXTRA_TITLE, "mustanadati-backup.zip")
        }
        try {
            startActivityForResult(intent, requestCode)
        } catch (error: Exception) {
            pendingResult = null
            pendingRequestCode = null
            throw error
        }
    }

    @Deprecated("Handled for Android's document picker results.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pendingRequestCode) return
        val result = pendingResult ?: return
        pendingResult = null
        pendingRequestCode = null
        if (resultCode != RESULT_OK || data?.data == null) {
            result.success(null)
            return
        }
        try {
            val uri = data.data!!
            when (requestCode) {
                REQUEST_PDF -> result.success(copyPdf(uri))
                REQUEST_BACKUP -> {
                    writeBackup(uri)
                    result.success(true)
                }
                REQUEST_RESTORE -> result.success(restoreBackup(uri))
            }
        } catch (error: Exception) {
            result.error("LOCAL_OPERATION_FAILED", error.message ?: "تعذر إكمال العملية.", null)
        }
    }

    private fun copyPdf(uri: Uri): Map<String, String> {
        val input = contentResolver.openInputStream(uri) ?: error("تعذر قراءة ملف PDF.")
        val name = "${UUID.randomUUID()}.pdf"
        val target = File(documentsDirectory(), name)
        input.use { source -> target.outputStream().use { output -> source.copyTo(output) } }
        return mapOf("pdfName" to name, "displayName" to displayName(uri))
    }

    private fun openPdf(name: String?, title: String?) {
        val safeName = name ?: error("اسم ملف PDF غير موجود.")
        require(safeName.matches(Regex("[a-f0-9-]+\\.pdf"))) { "اسم ملف PDF غير صالح." }
        val file = File(documentsDirectory(), safeName)
        require(file.isFile) { "ملف PDF غير موجود." }
        startActivity(Intent(this, PdfViewerActivity::class.java).apply {
            putExtra(PdfViewerActivity.EXTRA_PDF_NAME, file.name)
            putExtra(PdfViewerActivity.EXTRA_TITLE, title)
        })
    }

    private fun deletePdf(name: String?) {
        val safeName = name ?: error("اسم ملف PDF غير موجود.")
        require(safeName.matches(Regex("[a-f0-9-]+\\.pdf"))) { "اسم ملف PDF غير صالح." }
        val file = File(documentsDirectory(), safeName)
        if (file.exists()) check(file.delete()) { "تعذر حذف ملف PDF." }
    }

    private fun writeBackup(uri: Uri) {
        val records = recordsJson()
        val metadata = JSONObject().put("version", 1).put("documents", records).toString()
        val stream = contentResolver.openOutputStream(uri) ?: error("تعذر إنشاء ملف النسخة الاحتياطية.")
        stream.use { destination ->
            ZipOutputStream(destination).use { zip ->
                zip.putNextEntry(ZipEntry("metadata.json"))
                zip.write(metadata.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                for (index in 0 until records.length()) {
                    val name = records.getJSONObject(index).optString("pdfName")
                    if (name.isBlank() || name == "null") continue
                    require(name.matches(Regex("[a-f0-9-]+\\.pdf"))) { "اسم ملف PDF غير صالح." }
                    val file = File(documentsDirectory(), name)
                    require(file.isFile) { "ملف PDF غير موجود: $name" }
                    zip.putNextEntry(ZipEntry("files/$name"))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    private fun restoreBackup(uri: Uri): List<Map<String, Any?>> {
        val attachments = mutableMapOf<String, ByteArray>()
        var metadata: String? = null
        var totalBytes = 0
        val input = contentResolver.openInputStream(uri) ?: error("تعذر قراءة النسخة الاحتياطية.")
        input.use { source ->
            ZipInputStream(source).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory && entry.name == "metadata.json") {
                        metadata = zip.readLimited(MAX_BACKUP_BYTES).toString(Charsets.UTF_8)
                    } else if (!entry.isDirectory && entry.name.startsWith("files/")) {
                        val fileName = entry.name.removePrefix("files/")
                        require(fileName.matches(Regex("[a-f0-9-]+\\.pdf"))) { "ملف PDF غير صالح في النسخة." }
                        val bytes = zip.readLimited(MAX_FILE_BYTES)
                        totalBytes += bytes.size
                        require(totalBytes <= MAX_BACKUP_BYTES) { "حجم النسخة الاحتياطية أكبر من المسموح." }
                        attachments[fileName] = bytes
                    }
                    zip.closeEntry()
                }
            }
        }
        val sourceRecords = JSONObject(metadata ?: error("النسخة الاحتياطية لا تحتوي على بيانات."))
            .getJSONArray("documents")
        val restored = mutableListOf<Map<String, Any?>>()
        for (index in 0 until sourceRecords.length()) {
            val item = sourceRecords.getJSONObject(index)
            val oldPdfName = item.optString("pdfName").takeUnless { it.isBlank() || it == "null" }
            val newPdfName = if (oldPdfName == null) null else {
                val bytes = attachments[oldPdfName] ?: error("ملف PDF مفقود من النسخت الاحتياطية.")
                "${UUID.randomUUID()}.pdf".also { File(documentsDirectory(), it).writeBytes(bytes) }
            }
            restored.add(
                mapOf(
                    "id" to UUID.randomUUID().toString(),
                    "name" to item.getString("name"),
                    "expiry" to item.getString("expiry"),
                    "pdfName" to newPdfName,
                    "pdfLabel" to item.optString("pdfLabel", "ملف PDF")
                )
            )
        }
        saveRecords(restored)
        return restored
    }

    private fun recordsJson(): JSONArray {
        val json = preferences().getString(KEY_RECORDS, null) ?: return JSONArray()
        return JSONArray(json)
    }

    private fun readRecords(): List<Map<String, Any?>> {
        val array = recordsJson()
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            mapOf(
                "id" to item.getString("id"),
                "name" to item.getString("name"),
                "expiry" to item.getString("expiry"),
                "pdfName" to item.optString("pdfName").takeUnless { it.isBlank() || it == "null" },
                "pdfLabel" to item.optString("pdfLabel").takeUnless { it.isBlank() || it == "null" }
            )
        }
    }

    private fun saveRecords(records: List<*>) {
        val array = JSONArray()
        records.forEach { raw ->
            val record = raw as? Map<*, *> ?: error("بيانات مستند غير صالحة.")
            array.put(
                JSONObject()
                    .put("id", record["id"]?.toString() ?: UUID.randomUUID().toString())
                    .put("name", record["name"]?.toString() ?: error("اسم المستند مطلوب."))
                    .put("expiry", record["expiry"]?.toString() ?: error("تاريخ الانتهاء مطلوب."))
                    .put("pdfName", record["pdfName"] ?: JSONObject.NULL)
                    .put("pdfLabel", record["pdfLabel"] ?: JSONObject.NULL)
            )
        }
        check(preferences().edit().putString(KEY_RECORDS, array.toString()).commit()) {
            "تعذر حفظ بيانات المستندات."
        }
    }

    private fun setPassword(password: String): Boolean {
        require(password.length >= MIN_PASSWORD_LENGTH) { "استخدم 6 أحرف على الأقل." }
        val salt = ByteArray(PASSWORD_SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val hash = passwordHash(password, salt)
        return preferences().edit()
            .putString(KEY_PASSWORD_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_PASSWORD_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .commit()
    }

    private fun verifyPassword(password: String): Boolean {
        val saltText = preferences().getString(KEY_PASSWORD_SALT, null) ?: return false
        val hashText = preferences().getString(KEY_PASSWORD_HASH, null) ?: return false
        return try {
            val salt = Base64.decode(saltText, Base64.NO_WRAP)
            val expected = Base64.decode(hashText, Base64.NO_WRAP)
            MessageDigest.isEqual(expected, passwordHash(password, salt))
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun passwordHash(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, PASSWORD_HASH_ITERATIONS, PASSWORD_HASH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) return cursor.getString(0) ?: "ملف PDF"
            }
        return "ملف PDF"
    }

    private fun documentsDirectory(): File = File(filesDir, "documents").apply {
        if (!exists()) check(mkdirs()) { "تعذر إنشاء مجلد المستندات." }
    }

    private fun preferences() = getSharedPreferences(PREFERENCES, MODE_PRIVATE)

    private fun java.io.InputStream.readLimited(limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { "حجم ملف النسخة الاحتياطية أكبر من المسموح." }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    companion object {
        private const val CHANNEL = "com.example.mustanadati/storage"
        private const val REQUEST_PDF = 1
        private const val REQUEST_BACKUP = 2
        private const val REQUEST_RESTORE = 3
        private const val PREFERENCES = "personal_documents"
        private const val KEY_RECORDS = "records"
        private const val KEY_PASSWORD_SALT = "password_salt"
        private const val KEY_PASSWORD_HASH = "password_hash"
        private const val MIN_PASSWORD_LENGTH = 6
        private const val PASSWORD_SALT_BYTES = 16
        private const val PASSWORD_HASH_ITERATIONS = 210_000
        private const val PASSWORD_HASH_BITS = 256
        private const val MAX_FILE_BYTES = 50 * 1024 * 1024
        private const val MAX_BACKUP_BYTES = 200 * 1024 * 1024
    }
}

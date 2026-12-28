package com.example.mustanadati

import android.content.Intent
import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.widget.EditText
import android.widget.Toast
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
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

class MainActivity : FlutterActivity() {
    private var pendingResult: MethodChannel.Result? = null
    private var pendingRequestCode: Int? = null
    private var pendingPassword: String? = null
    private var appKey: ByteArray? = null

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
                    "pickPdf" -> launchPicker(result, REQUEST_PDF, "*/*", false)
                    "createBackup" -> promptPassword("كلمة المرور للنسخة الاحتياطية") { password ->
                        if (verifyPassword(password)) {
                            pendingPassword = password
                            launchPicker(result, REQUEST_BACKUP, "application/zip", true)
                        } else {
                            result.error("WRONG_PASSWORD", "كلمة المرور غير صحيحة.", null)
                        }
                    }

                    "restoreBackup" -> promptPassword("كلمة المرور لفك النسخة الاحتياطية") { password ->
                        if (verifyPassword(password)) {
                            pendingPassword = password
                            launchPicker(result, REQUEST_RESTORE, "application/zip", false)
                        } else {
                            result.error("WRONG_PASSWORD", "كلمة المرور غير صحيحة.", null)
                        }
                    }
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

    private fun promptPassword(title: String, onSuccess: (String) -> Unit) {
        val input = EditText(this).apply {
            hint = "كلمة المرور"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("أدخل كلمة المرور الخاصة بالتطبيق.")
            .setView(input)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("متابعة", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val password = input.text.toString()
                if (password.isEmpty()) {
                    input.error = "اكتب كلمة المرور"
                    return@setOnClickListener
                }
                dialog.dismiss()
                onSuccess(password)
            }
        }
        dialog.show()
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
            pendingPassword = null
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
        val input = contentResolver.openInputStream(uri) ?: error("تعذر قراءة الملف.")
        val sourceName = displayName(uri)
        val originalExtension = sourceName.substringAfterLast('.', "file")
            .lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .take(10)
            .ifBlank { "file" }
        val name = "${UUID.randomUUID()}.$originalExtension.enc"
        val target = File(documentsDirectory(), name)
        val plaintext = input.use { source -> source.readBytes() }
        require(plaintext.size <= MAX_FILE_BYTES) { "حجم الملف أكبر من الحد المسموح." }
        val encrypted = encryptBytes(plaintext, requireNotNull(appKey), "DOCUMENT")
        target.writeBytes(encrypted)
        return mapOf("pdfName" to name, "displayName" to sourceName)
    }

    private fun openPdf(name: String?, title: String?) {
        val safeName = name ?: error("اسم الملف غير موجود.")
        require(safeName.matches(Regex("[a-f0-9-]+\\.[a-z0-9]{1,10}\\.enc"))) { "اسم الملف غير صالح." }
        val file = File(documentsDirectory(), safeName)
        require(file.isFile) { "الملف غير موجود." }
        val encrypted = file.readBytes()
        val plaintext = decryptBytes(encrypted, requireNotNull(appKey), "DOCUMENT")
        val extension = safeName.removeSuffix(".enc").substringAfterLast(".", "bin")
        val viewDir = File(cacheDir, "pdf-view").apply { if (!exists()) mkdirs() }
        val tempName = "view_${UUID.randomUUID()}.$extension"
        val tempFile = File(viewDir, tempName)
        tempFile.writeBytes(plaintext)
        val uri = Uri.Builder()
            .scheme("content")
            .authority("$packageName.files")
            .appendPath("cache")
            .appendPath(tempName)
            .build()
        when {
            extension.equals("pdf", ignoreCase = true) -> {
                startActivity(Intent(this, PdfViewerActivity::class.java).apply {
                    putExtra(PdfViewerActivity.EXTRA_PDF_NAME, tempName)
                    putExtra(PdfViewerActivity.EXTRA_TITLE, title)
                })
            }
            extension.lowercase() in IMAGE_EXTENSIONS -> {
                startActivity(Intent(this, ImageViewerActivity::class.java).apply {
                    putExtra(ImageViewerActivity.EXTRA_IMAGE_NAME, tempName)
                    putExtra(ImageViewerActivity.EXTRA_TITLE, title)
                })
            }
            else -> {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mimeTypeForExtension(extension))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                check(intent.resolveActivity(packageManager) != null) { "لا يوجد تطبيق لفتح هذا النوع من الملفات." }
                startActivity(intent)
            }
        }
    }

    private fun deletePdf(name: String?) {
        val safeName = name ?: error("اسم ملف PDF غير موجود.")
        require(safeName.matches(Regex("[a-f0-9-]+\\.[a-z0-9]{1,10}\\.enc"))) { "اسم الملف غير صالح." }
        val file = File(documentsDirectory(), safeName)
        if (file.exists()) check(file.delete()) { "تعذر حذف ملف PDF." }
    }

    private fun writeBackup(uri: Uri) {
        val records = recordsJson()
        val metadata = JSONObject().put("version", 1).put("documents", records).toString()
        val stream = contentResolver.openOutputStream(uri) ?: error("تعذر إنشاء ملف النسخة الاحتياطية.")
        stream.use { destination ->
            val zipBytes = java.io.ByteArrayOutputStream().use { zipOutput ->
                ZipOutputStream(zipOutput).use { zip ->
                zip.putNextEntry(ZipEntry("metadata.json"))
                zip.write(metadata.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                for (index in 0 until records.length()) {
                    val name = records.getJSONObject(index).optString("pdfName")
                    if (name.isBlank() || name == "null") continue
                    require(name.matches(Regex("[a-f0-9-]+\\.[a-z0-9]{1,10}\\.enc"))) { "اسم الملف غير صالح." }
                    val file = File(documentsDirectory(), name)
                    require(file.isFile) { "الملف غير موجود: $name" }
                    zip.putNextEntry(ZipEntry("files/$name"))
                    val plaintext = decryptBytes(file.readBytes(), requireNotNull(appKey), "DOCUMENT")
                    zip.write(plaintext)
                    zip.closeEntry()
                }
                }
                zipOutput.toByteArray()
            }
            val password = pendingPassword ?: error("كلمة المرور غير متاحة.")
            val encryptedBackup = encryptBackup(zipBytes, password)
            destination.write(encryptedBackup)
        }
        pendingPassword = null
    }

    private fun restoreBackup(uri: Uri): List<Map<String, Any?>> {
        val attachments = mutableMapOf<String, ByteArray>()
        var metadata: String? = null
        var totalBytes = 0
        val input = contentResolver.openInputStream(uri) ?: error("تعذر قراءة النسخة الاحتياطية.")
        input.use { source ->
            val encryptedBackup = source.readBytes()
            val password = pendingPassword ?: error("كلمة المرور غير متاحة.")
            val zipBytes = decryptBackup(encryptedBackup, password)
            ZipInputStream(zipBytes.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory && entry.name == "metadata.json") {
                        metadata = zip.readLimited(MAX_BACKUP_BYTES).toString(Charsets.UTF_8)
                    } else if (!entry.isDirectory && entry.name.startsWith("files/")) {
                        val fileName = entry.name.removePrefix("files/")
                        require(fileName.matches(Regex("[a-f0-9-]+\\.[a-z0-9]{1,10}\\.enc"))) { "ملف غير صالح في النسخة." }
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
                val bytes = attachments[oldPdfName] ?: error("ملف مفقود من النسخة الاحتياطية.")
                val extension = oldPdfName
                    .removeSuffix(".enc")
                    .substringAfterLast(".", "file")
                    .lowercase()
                    .replace(Regex("[^a-z0-9]"), "")
                    .take(10)
                    .ifBlank { "file" }
                val newName = "${UUID.randomUUID()}.$extension.enc"
                val encrypted = encryptBytes(bytes, requireNotNull(appKey), "DOCUMENT")
                File(documentsDirectory(), newName).writeBytes(encrypted)
                newName
            }
            restored.add(
                mapOf(
                    "id" to UUID.randomUUID().toString(),
                    "name" to item.getString("name"),
                    "expiry" to item.optString("expiry"),
                    "expiryCalendar" to item.optString("expiryCalendar", "gregorian"),
                    "pdfName" to newPdfName,
                    "pdfLabel" to item.optString("pdfLabel", "ملف PDF")
                )
            )
        }
        saveRecords(restored)
        pendingPassword = null
        return restored
    }

    private fun recordsJson(): JSONArray {
        val encrypted = preferences().getString(KEY_RECORDS_ENCRYPTED, null)
        if (encrypted != null) {
            val decrypted = decryptBytes(
                Base64.decode(encrypted, Base64.NO_WRAP),
                requireNotNull(appKey),
                "RECORDS"
            )
            return JSONArray(decrypted.toString(Charsets.UTF_8))
        }
        val plain = preferences().getString(KEY_RECORDS, null) ?: return JSONArray()
        val array = JSONArray(plain)
        migrateLegacyRecords(array)
        return array
    }

    private fun readRecords(): List<Map<String, Any?>> {
        val array = recordsJson()
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            mapOf(
                "id" to item.getString("id"),
                "name" to item.getString("name"),
                "expiry" to item.optString("expiry"),
                "expiryCalendar" to item.optString("expiryCalendar", "gregorian"),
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
                    .put("expiry", record["expiry"]?.toString() ?: "")
                    .put("expiryCalendar", record["expiryCalendar"]?.toString() ?: "gregorian")
                    .put("pdfName", record["pdfName"] ?: JSONObject.NULL)
                    .put("pdfLabel", record["pdfLabel"] ?: JSONObject.NULL)
            )
        }
        val encrypted = encryptBytes(
            array.toString().toByteArray(Charsets.UTF_8),
            requireNotNull(appKey),
            "RECORDS"
        )
        check(preferences().edit()
            .putString(KEY_RECORDS_ENCRYPTED, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .remove(KEY_RECORDS)
            .commit()) {
            "تعذر حفظ بيانات المستندات."
        }
    }

    private fun migrateLegacyRecords(array: JSONArray) {
        val key = requireNotNull(appKey)
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            val oldName = item.optString("pdfName").takeUnless { it.isBlank() || it == "null" }
                ?: continue
            if (oldName.endsWith(".enc")) continue
            val oldFile = File(documentsDirectory(), oldName)
            if (!oldFile.isFile) continue
            val extension = oldName.substringAfterLast('.', "file")
                .lowercase()
                .replace(Regex("[^a-z0-9]"), "")
                .take(10)
                .ifBlank { "file" }
            val newName = "${UUID.randomUUID()}.$extension.enc"
            val encrypted = encryptBytes(oldFile.readBytes(), key, "DOCUMENT")
            File(documentsDirectory(), newName).writeBytes(encrypted)
            item.put("pdfName", newName)
            check(oldFile.delete()) { "تعذر إزالة ملف غير مشفر قديم." }
        }
        saveRecords(
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                mapOf(
                    "id" to item.getString("id"),
                    "name" to item.getString("name"),
                    "expiry" to item.optString("expiry"),
                    "expiryCalendar" to item.optString("expiryCalendar", "gregorian"),
                    "pdfName" to item.optString("pdfName").takeUnless { it.isBlank() || it == "null" },
                    "pdfLabel" to item.optString("pdfLabel").takeUnless { it.isBlank() || it == "null" }
                )
            }
        )
    }

    private fun sha256(value: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(value)

    private fun encryptBytes(plaintext: ByteArray, key: ByteArray, aad: String): ByteArray {
        val nonce = ByteArray(FILE_NONCE_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val encrypted = cipher.doFinal(plaintext)
        return FILE_MAGIC + nonce + encrypted
    }

    private fun decryptBytes(encrypted: ByteArray, key: ByteArray, aad: String): ByteArray {
        require(encrypted.size >= FILE_MAGIC.size + FILE_NONCE_BYTES + GCM_TAG_BYTES) {
            "البيانات المشفرة غير صالحة."
        }
        require(encrypted.copyOf(FILE_MAGIC.size).contentEquals(FILE_MAGIC)) {
            "صيغة التشفير غير صالحة."
        }
        val nonceStart = FILE_MAGIC.size
        val nonce = encrypted.copyOfRange(nonceStart, nonceStart + FILE_NONCE_BYTES)
        val ciphertext = encrypted.copyOfRange(nonceStart + FILE_NONCE_BYTES, encrypted.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(ciphertext)
    }

    private fun encryptBackup(plaintext: ByteArray, password: String): ByteArray {
        val salt = ByteArray(PASSWORD_SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val key = passwordHash(password, salt)
        val nonce = ByteArray(FILE_NONCE_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        cipher.updateAAD(BACKUP_AAD.toByteArray(Charsets.UTF_8))
        val encrypted = cipher.doFinal(plaintext)
        return BACKUP_MAGIC + salt + nonce + encrypted
    }

    private fun decryptBackup(encrypted: ByteArray, password: String): ByteArray {
        val headerSize = BACKUP_MAGIC.size + PASSWORD_SALT_BYTES + FILE_NONCE_BYTES
        require(encrypted.size >= headerSize + GCM_TAG_BYTES) {
            "النسخة الاحتياطية مشفرة أو تالفة."
        }
        require(encrypted.copyOf(BACKUP_MAGIC.size).contentEquals(BACKUP_MAGIC)) {
            "صيغة النسخة الاحتياطية غير مدعومة."
        }
        val saltStart = BACKUP_MAGIC.size
        val nonceStart = saltStart + PASSWORD_SALT_BYTES
        val salt = encrypted.copyOfRange(saltStart, nonceStart)
        val nonce = encrypted.copyOfRange(nonceStart, nonceStart + FILE_NONCE_BYTES)
        val ciphertext = encrypted.copyOfRange(nonceStart + FILE_NONCE_BYTES, encrypted.size)
        val key = passwordHash(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        cipher.updateAAD(BACKUP_AAD.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(ciphertext)
    }

    private fun setPassword(password: String): Boolean {
        require(password.length >= MIN_PASSWORD_LENGTH) { "استخدم 6 أحرف على الأقل." }
        val salt = ByteArray(PASSWORD_SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val key = passwordHash(password, salt)
        val saved = preferences().edit()
            .putString(KEY_PASSWORD_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_PASSWORD_HASH, Base64.encodeToString(key.copyOf().let { sha256(it) }, Base64.NO_WRAP))
            .commit()
        if (saved) appKey = key
        return saved
    }

    private fun verifyPassword(password: String): Boolean {
        val saltText = preferences().getString(KEY_PASSWORD_SALT, null) ?: return false
        val hashText = preferences().getString(KEY_PASSWORD_HASH, null) ?: return false
        return try {
            val salt = Base64.decode(saltText, Base64.NO_WRAP)
            val expected = Base64.decode(hashText, Base64.NO_WRAP)
            val key = passwordHash(password, salt)
            val acceptedDirect = MessageDigest.isEqual(expected, key)
            val acceptedSha256 = MessageDigest.isEqual(expected, sha256(key))
            val accepted = acceptedDirect || acceptedSha256
            if (accepted) {
                appKey = key
                if (acceptedDirect) {
                    preferences().edit()
                        .putString(KEY_PASSWORD_HASH, Base64.encodeToString(sha256(key), Base64.NO_WRAP))
                        .commit()
                }
            }
            accepted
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

    private fun mimeTypeForExtension(extension: String): String = when (
        extension.lowercase().removePrefix(".")
    ) {
        "pdf" -> "application/pdf"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "doc" -> "application/msword"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xls" -> "application/vnd.ms-excel"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "txt" -> "text/plain"
        "zip" -> "application/zip"
        else -> "application/octet-stream"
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
        private const val KEY_RECORDS_ENCRYPTED = "records_encrypted"
        private const val KEY_PASSWORD_SALT = "password_salt"
        private const val KEY_PASSWORD_HASH = "password_hash"
        private const val MIN_PASSWORD_LENGTH = 6
        private const val PASSWORD_SALT_BYTES = 16
        private const val PASSWORD_HASH_ITERATIONS = 210_000
        private const val PASSWORD_HASH_BITS = 256
        private const val MAX_FILE_BYTES = 50 * 1024 * 1024
        private const val MAX_BACKUP_BYTES = 200 * 1024 * 1024
        private const val FILE_NONCE_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = 16
        private const val BACKUP_AAD = "MUSTANADATI_BACKUP_V1"
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")
        private val FILE_MAGIC = "ENC1".toByteArray(Charsets.US_ASCII)
        private val BACKUP_MAGIC = "MBK1".toByteArray(Charsets.US_ASCII)
    }
}

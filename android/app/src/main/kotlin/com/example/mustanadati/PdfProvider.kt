package com.example.mustanadati

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

class PdfProvider : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri): String =
        mimeTypeForExtension(uri.lastPathSegment?.substringAfterLast('.', "") ?: "")

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val file = resolve(uri)
        val columns = projection?.toList() ?: listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns.toTypedArray()).apply {
            addRow(columns.map { column ->
                when (column) {
                    OpenableColumns.DISPLAY_NAME -> file.name
                    OpenableColumns.SIZE -> file.length()
                    else -> null
                }
            })
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(mode == "r") { "Read-only access is supported." }
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    private fun resolve(uri: Uri): File {
        val name = uri.lastPathSegment ?: throw IllegalArgumentException("Missing PDF name.")
        val cachePrefix = uri.pathSegments.contains("cache")
        if (cachePrefix) {
            require(name.matches(Regex("view_[a-f0-9-]+\\.[a-z0-9]{1,10}"))) {
                "Invalid cached document name."
            }
            val directory = File(requireNotNull(context).cacheDir, "pdf-view").canonicalFile
            val file = File(directory, name).canonicalFile
            require(file.parentFile == directory && file.isFile) { "PDF not found." }
            return file
        }
        require(name.matches(Regex("[a-f0-9-]+\\.[a-z0-9]{1,10}\\.enc"))) { "Invalid document name." }
        val directory = File(requireNotNull(context).filesDir, "documents").canonicalFile
        val file = File(directory, name).canonicalFile
        require(file.parentFile == directory && file.isFile) { "PDF not found." }
        return file
    }

    private fun mimeTypeForExtension(extension: String): String = when (extension.lowercase()) {
        "pdf" -> "application/pdf"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        else -> "application/octet-stream"
    }
}

package com.example.mustanadati

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File

class ImageViewerActivity : Activity() {
    private var imageFile: File? = null
    private lateinit var image: ImageView
    private lateinit var imageUri: Uri

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
            android.view.WindowManager.LayoutParams.FLAG_SECURE
        )
        try {
            val name = intent.getStringExtra(EXTRA_IMAGE_NAME)
                ?: error("اسم ملف الصورة غير موجود.")
            require(name.matches(Regex("view_[a-f0-9-]+\\.(jpg|jpeg|png|gif|webp|bmp)"))) {
                "اسم ملف الصورة غير صالح."
            }
            val directory = File(cacheDir, "pdf-view").canonicalFile
            val file = File(directory, name).canonicalFile
            require(file.parentFile == directory && file.isFile) { "ملف الصورة غير موجود." }
            imageFile = file
            imageUri = Uri.Builder()
                .scheme("content")
                .authority("$packageName.files")
                .appendPath("cache")
                .appendPath(file.name)
                .build()
            buildViewer(intent.getStringExtra(EXTRA_TITLE) ?: "عرض الصورة")
            showImage(file)
        } catch (error: Exception) {
            Toast.makeText(this, error.message ?: "تعذر عرض الصورة.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun buildViewer(title: String) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(245, 247, 250))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        header.addView(TextView(this).apply {
            text = title
            textSize = 18f
            setTextColor(Color.rgb(18, 48, 71))
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, dp(52), 1f))
        header.addView(Button(this).apply {
            text = "مشاركة"
            isAllCaps = false
            setCompoundDrawablesWithIntrinsicBounds(android.R.drawable.ic_menu_share, 0, 0, 0)
            setOnClickListener { shareImage() }
        })
        root.addView(header)

        image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.WHITE)
            contentDescription = "الصورة المرفقة"
        }
        root.addView(image, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ).apply {
            setMargins(dp(12), dp(4), dp(12), dp(12))
        })
        setContentView(root)
    }

    private fun showImage(file: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "ملف الصورة غير صالح." }
        val maxDimension = 2400
        var sampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > maxDimension) {
            sampleSize *= 2
        }
        val bitmap = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sampleSize }
        ) ?: error("تعذر قراءة الصورة.")
        image.setImageBitmap(bitmap)
    }

    private fun shareImage() {
        val extension = imageFile?.extension?.lowercase() ?: "jpg"
        val mimeType = when (extension) {
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            else -> "image/jpeg"
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, imageUri)
            clipData = ClipData.newUri(contentResolver, "صورة المستند", imageUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, "مشاركة الصورة"))
    }

    override fun onDestroy() {
        if (::image.isInitialized) image.setImageDrawable(null)
        imageFile?.delete()
        imageFile = null
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_IMAGE_NAME = "image_name"
        const val EXTRA_TITLE = "title"
    }
}

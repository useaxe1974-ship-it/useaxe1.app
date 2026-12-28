package com.example.mustanadati

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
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

class PdfViewerActivity : Activity() {
    private var renderer: PdfRenderer? = null
    private var bitmap: Bitmap? = null
    private var temporaryPdf: File? = null
    private var pageIndex = 0
    private lateinit var image: ImageView
    private lateinit var pageLabel: TextView
    private lateinit var previousButton: Button
    private lateinit var nextButton: Button
    private lateinit var pdfUri: Uri

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
            android.view.WindowManager.LayoutParams.FLAG_SECURE
        )
        try {
            val name = intent.getStringExtra(EXTRA_PDF_NAME)
                ?: error("اسم ملف PDF غير موجود.")
            require(name.matches(Regex("view_[a-f0-9-]+\\.pdf"))) { "اسم ملف PDF غير صالح." }
            val file = File(File(cacheDir, "pdf-view"), name).canonicalFile
            val directory = File(cacheDir, "pdf-view").canonicalFile
            require(file.parentFile == directory && file.isFile) { "ملف PDF غير موجود." }
            temporaryPdf = file
            pdfUri = Uri.Builder()
                .scheme("content")
                .authority("$packageName.files")
                .appendPath("cache")
                .appendPath(file.name)
                .build()
            renderer = PdfRenderer(android.os.ParcelFileDescriptor.open(
                file,
                android.os.ParcelFileDescriptor.MODE_READ_ONLY
            ))
            buildViewer(intent.getStringExtra(EXTRA_TITLE) ?: "عرض المستند")
            renderPage()
        } catch (error: Exception) {
            Toast.makeText(this, error.message ?: "تعذر عرض المستند.", Toast.LENGTH_LONG).show()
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
            setOnClickListener { sharePdf() }
        })
        root.addView(header)

        image = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.WHITE)
            contentDescription = "صفحة من المستند"
        }
        root.addView(image, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ).apply {
            setMargins(dp(12), dp(4), dp(12), dp(4))
        })

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(8), dp(8), dp(8), dp(12))
        }
        previousButton = Button(this).apply {
            text = "السابق"
            isAllCaps = false
            setOnClickListener {
                if (pageIndex > 0) {
                    pageIndex--
                    renderPage()
                }
            }
        }
        pageLabel = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(18, 48, 71))
            textSize = 15f
        }
        nextButton = Button(this).apply {
            text = "التالي"
            isAllCaps = false
            setOnClickListener {
                if (pageIndex < (renderer?.pageCount ?: 0) - 1) {
                    pageIndex++
                    renderPage()
                }
            }
        }
        controls.addView(previousButton)
        controls.addView(pageLabel, LinearLayout.LayoutParams(dp(110), dp(48)))
        controls.addView(nextButton)
        root.addView(controls)
        setContentView(root)
    }

    private fun renderPage() {
        val pdf = renderer ?: return
        val page = pdf.openPage(pageIndex)
        try {
            bitmap?.recycle()
            val maxDimension = 2400
            val scale = minOf(
                1f,
                maxDimension.toFloat() / maxOf(page.width, page.height)
            )
            bitmap = Bitmap.createBitmap(
                (page.width * scale).toInt().coerceAtLeast(1),
                (page.height * scale).toInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888
            ).also { page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
            image.setImageBitmap(bitmap)
            pageLabel.text = "${pageIndex + 1} / ${pdf.pageCount}"
            previousButton.isEnabled = pageIndex > 0
            nextButton.isEnabled = pageIndex < pdf.pageCount - 1
        } finally {
            page.close()
        }
    }

    private fun sharePdf() {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, pdfUri)
            clipData = ClipData.newUri(contentResolver, "مستند PDF", pdfUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, "مشاركة المستند"))
    }

    override fun onDestroy() {
        if (::image.isInitialized) image.setImageDrawable(null)
        bitmap?.recycle()
        bitmap = null
        renderer?.close()
        renderer = null
        temporaryPdf?.delete()
        temporaryPdf = null
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_PDF_NAME = "pdf_name"
        const val EXTRA_TITLE = "title"
    }
}

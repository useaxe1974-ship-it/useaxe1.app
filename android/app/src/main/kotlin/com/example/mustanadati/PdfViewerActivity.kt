package com.example.mustanadati

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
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
    private var pageIndex = 0
    private lateinit var image: ImageView
    private lateinit var pageLabel: TextView
    private lateinit var previousButton: Button
    private lateinit var nextButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
            android.view.WindowManager.LayoutParams.FLAG_SECURE
        )
        try {
            val name = intent.getStringExtra(EXTRA_PDF_NAME)
                ?: error("اسم ملف PDF غير موجود.")
            require(name.matches(Regex("[a-f0-9-]+\\.pdf"))) { "اسم ملف PDF غير صالح." }
            val file = File(File(filesDir, "documents"), name).canonicalFile
            val directory = File(filesDir, "documents").canonicalFile
            require(file.parentFile == directory && file.isFile) { "ملف PDF غير موجود." }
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
        val header = TextView(this).apply {
            text = title
            textSize = 18f
            setTextColor(Color.rgb(18, 48, 71))
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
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

    override fun onDestroy() {
        if (::image.isInitialized) image.setImageDrawable(null)
        bitmap?.recycle()
        bitmap = null
        renderer?.close()
        renderer = null
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_PDF_NAME = "pdf_name"
        const val EXTRA_TITLE = "title"
    }
}

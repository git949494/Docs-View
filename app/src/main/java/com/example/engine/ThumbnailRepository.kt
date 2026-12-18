package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.example.model.DocumentFormat
import com.example.model.DocumentItem
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ThumbnailRepository(private val context: Context) {

  private val memoryCache =
    object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
      override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

  private val diskCacheDir: File by lazy {
    File(context.cacheDir, "doc_thumbs").apply { if (!exists()) mkdirs() }
  }

  suspend fun getThumbnail(doc: DocumentItem): Bitmap? =
    withContext(Dispatchers.IO) {
      val cacheKey = hashKey("${doc.id}:${doc.sizeBytes}:${doc.lastModified}")
      memoryCache.get(cacheKey)?.let { return@withContext it }

      val diskFile = File(diskCacheDir, "$cacheKey.png")
      if (diskFile.exists() && diskFile.length() > 0L) {
        val decoded = runCatching { BitmapFactory.decodeFile(diskFile.absolutePath) }.getOrNull()
        if (decoded != null) {
          memoryCache.put(cacheKey, decoded)
          return@withContext decoded
        }
      }

      val generated = runCatching { generateThumbnail(doc) }.getOrNull()
      if (generated != null) {
        memoryCache.put(cacheKey, generated)
        runCatching {
          FileOutputStream(diskFile).use { out ->
            generated.compress(Bitmap.CompressFormat.PNG, 90, out)
          }
        }
      }
      generated
    }

  private fun generateThumbnail(doc: DocumentItem): Bitmap? {
    if (doc.format == DocumentFormat.PDF) {
      return renderPdfThumbnail(doc)
    }
    val bytes = readSampleBytes(doc, maxBytes = 8 * 1024 * 1024) ?: return null
    return when (doc.format) {
      DocumentFormat.XLS,
      DocumentFormat.XLSX,
      DocumentFormat.ODS -> {
        val parsed = SpreadsheetParser.parse(bytes, doc.format.extension)
        val firstSheet = parsed.sheets.firstOrNull() ?: return null
        PageCanvasRenderer.renderSpreadsheetThumbnail(firstSheet, 220, 270)
      }
      DocumentFormat.PPT,
      DocumentFormat.PPTX,
      DocumentFormat.ODP -> {
        val slides = DocumentContentParser.parsePresentation(bytes, doc.format.extension)
        val first = slides.firstOrNull() ?: return null
        PageCanvasRenderer.renderSlideBitmap(first, slides.size.coerceAtLeast(1), targetWidth = 260)
      }
      DocumentFormat.OFD -> {
        val pages = DocumentContentParser.parseOfd(bytes)
        val first = pages.firstOrNull() ?: return null
        PageCanvasRenderer.renderOfdPageBitmap(first, targetWidth = 220)
      }
      DocumentFormat.DOC,
      DocumentFormat.DOCX,
      DocumentFormat.ODT,
      DocumentFormat.RTF,
      DocumentFormat.TXT -> {
        val blocks = DocumentContentParser.parseWordOrText(bytes, doc.format.extension)
        val firstPage =
          PageCanvasRenderer.paginateWordBlocks(
            blocks.take(28),
            monospace = doc.format == DocumentFormat.TXT,
          ).firstOrNull() ?: return null
        PageCanvasRenderer.renderDocumentPageBitmap(firstPage, targetWidth = 220)
      }
      DocumentFormat.PDF -> null
    }
  }

  private fun renderPdfThumbnail(doc: DocumentItem): Bitmap? {
    val pfd = openSeekablePdfDescriptor(doc) ?: return null
    return pfd.use { descriptor ->
      PdfRenderer(descriptor).use { renderer ->
        if (renderer.pageCount <= 0) return null
        renderer.openPage(0).use { page ->
          val targetW = 220
          val ratio = page.height.toFloat() / page.width.coerceAtLeast(1)
          val targetH = (targetW * ratio).toInt().coerceIn(140, 340)
          val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
          Canvas(bmp).drawColor(Color.WHITE)
          page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
          bmp
        }
      }
    }
  }

  private fun openSeekablePdfDescriptor(doc: DocumentItem): ParcelFileDescriptor? {
    doc.filePath?.let { path ->
      val file = File(path)
      if (file.exists() && file.canRead()) {
        return runCatching {
          ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull()
      }
    }
    return runCatching {
      context.contentResolver.openFileDescriptor(doc.contentUri, "r")
    }.getOrNull()
      ?: runCatching {
        val temp = File(context.cacheDir, "thumb_tmp_${doc.id.hashCode()}.pdf")
        context.contentResolver.openInputStream(doc.contentUri)?.use { input ->
          temp.outputStream().use { output -> input.copyTo(output) }
        }
        ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
      }.getOrNull()
  }

  private fun readSampleBytes(doc: DocumentItem, maxBytes: Int): ByteArray? {
    return runCatching {
      val stream =
        doc.filePath?.let { File(it).takeIf { f -> f.canRead() }?.inputStream() }
          ?: context.contentResolver.openInputStream(doc.contentUri)
      stream?.use { input ->
        val raw = input.readBytes()
        if (raw.size > maxBytes) raw.copyOfRange(0, maxBytes) else raw
      }
    }.getOrNull()
  }

  fun readFullBytes(doc: DocumentItem): ByteArray? {
    return runCatching {
      val stream =
        doc.filePath?.let { File(it).takeIf { f -> f.canRead() }?.inputStream() }
          ?: context.contentResolver.openInputStream(doc.contentUri)
      stream?.use { it.readBytes() }
    }.getOrNull()
  }

  fun copyToTempFileForViewer(uri: Uri, nameHint: String): File? {
    return runCatching {
      val safeName = nameHint.replace(Regex("[^a-zA-Z0-9._-]"), "_")
      val out = File(context.cacheDir, "viewer_$safeName")
      context.contentResolver.openInputStream(uri)?.use { input ->
        out.outputStream().use { output -> input.copyTo(output) }
      } ?: return null
      out
    }.getOrNull()
  }

  private fun hashKey(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
    return digest.take(12).joinToString("") { "%02x".format(it) }
  }
}

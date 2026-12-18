package com.example.engine

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.model.DocumentFormat
import com.example.model.DocumentItem
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

sealed interface LoadedDocumentContent {
  data class Pdf(
    val pfd: ParcelFileDescriptor,
    val pageCount: Int,
  ) : LoadedDocumentContent

  data class VisualPages(
    val pages: List<VisualPageSource>,
  ) : LoadedDocumentContent

  data class Spreadsheet(
    val workbook: ParsedSpreadsheet,
  ) : LoadedDocumentContent
}

sealed interface VisualPageSource {
  val width: Int
  val height: Int

  data class WordPage(val page: PageCanvasRenderer.DocumentPage) : VisualPageSource {
    override val width: Int get() = page.width
    override val height: Int get() = page.height
  }

  data class SlidePage(val slide: SlideData, val totalSlides: Int) : VisualPageSource {
    override val width: Int get() = PageCanvasRenderer.SLIDE_WIDTH
    override val height: Int get() = PageCanvasRenderer.SLIDE_HEIGHT
  }

  data class OfdPageSource(val page: OfdPage) : VisualPageSource {
    override val width: Int get() = PageCanvasRenderer.A4_WIDTH
    override val height: Int
      get() =
        (PageCanvasRenderer.A4_WIDTH * (page.heightMm / page.widthMm.coerceAtLeast(1f)))
          .toInt()
          .coerceAtLeast(1)
  }
}

object DocumentActionsHelper {

  fun shareDocument(context: Context, doc: DocumentItem) {
    runCatching {
      val shareUri =
        if (doc.filePath != null) {
          val file = File(doc.filePath)
          if (file.exists()) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
          } else {
            doc.contentUri
          }
        } else {
          doc.contentUri
        }

      val intent =
        Intent(Intent.ACTION_SEND).apply {
          type = doc.format.mimeType
          putExtra(Intent.EXTRA_STREAM, shareUri)
          putExtra(Intent.EXTRA_SUBJECT, doc.name)
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      val chooser = Intent.createChooser(intent, "Share ${doc.name}")
      chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      context.startActivity(chooser)
    }.onFailure {
      Toast.makeText(context, "Unable to share this document", Toast.LENGTH_SHORT).show()
    }
  }

  fun printDocument(
    context: Context,
    doc: DocumentItem,
    loadedContent: LoadedDocumentContent?,
    thumbnailRepository: ThumbnailRepository,
  ) {
    val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
    if (printManager == null) {
      Toast.makeText(context, "Print service unavailable", Toast.LENGTH_SHORT).show()
      return
    }

    val adapter =
      when {
        doc.format == DocumentFormat.PDF -> {
          PdfStreamPrintAdapter(context, doc)
        }
        loadedContent is LoadedDocumentContent.VisualPages -> {
          VisualPagesPrintAdapter(context, doc.name, loadedContent.pages)
        }
        loadedContent is LoadedDocumentContent.Spreadsheet -> {
          SpreadsheetPrintAdapter(context, doc.name, loadedContent.workbook)
        }
        else -> {
          // Load synchronously on print background thread
          val bytes = thumbnailRepository.readFullBytes(doc)
          if (bytes == null) {
            Toast.makeText(context, "Unable to read document for printing", Toast.LENGTH_SHORT)
              .show()
            return
          }
          when (doc.format) {
            DocumentFormat.XLS,
            DocumentFormat.XLSX,
            DocumentFormat.ODS -> {
              SpreadsheetPrintAdapter(
                context,
                doc.name,
                SpreadsheetParser.parse(bytes, doc.format.extension),
              )
            }
            DocumentFormat.PPT,
            DocumentFormat.PPTX,
            DocumentFormat.ODP -> {
              val slides = DocumentContentParser.parsePresentation(bytes, doc.format.extension)
              VisualPagesPrintAdapter(
                context,
                doc.name,
                slides.map { VisualPageSource.SlidePage(it, slides.size) },
              )
            }
            DocumentFormat.OFD -> {
              val pages = DocumentContentParser.parseOfd(bytes)
              VisualPagesPrintAdapter(
                context,
                doc.name,
                pages.map { VisualPageSource.OfdPageSource(it) },
              )
            }
            else -> {
              val blocks = DocumentContentParser.parseWordOrText(bytes, doc.format.extension)
              val pages =
                PageCanvasRenderer.paginateWordBlocks(
                  blocks,
                  monospace = doc.format == DocumentFormat.TXT,
                )
              VisualPagesPrintAdapter(
                context,
                doc.name,
                pages.map { VisualPageSource.WordPage(it) },
              )
            }
          }
        }
      }

    printManager.print(doc.name, adapter, PrintAttributes.Builder().build())
  }

  private class PdfStreamPrintAdapter(
    private val context: Context,
    private val doc: DocumentItem,
  ) : PrintDocumentAdapter() {

    override fun onLayout(
      oldAttributes: PrintAttributes?,
      newAttributes: PrintAttributes,
      cancellationSignal: CancellationSignal?,
      callback: LayoutResultCallback,
      extras: Bundle?,
    ) {
      if (cancellationSignal?.isCanceled == true) {
        callback.onLayoutCancelled()
        return
      }
      val info =
        PrintDocumentInfo.Builder(doc.name)
          .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
          .build()
      callback.onLayoutFinished(info, true)
    }

    override fun onWrite(
      pages: Array<out PageRange>,
      destination: ParcelFileDescriptor,
      cancellationSignal: CancellationSignal?,
      callback: WriteResultCallback,
    ) {
      try {
        val input =
          doc.filePath?.let { File(it).takeIf { f -> f.canRead() }?.inputStream() }
            ?: context.contentResolver.openInputStream(doc.contentUri)
        if (input == null) {
          callback.onWriteFailed("Cannot open PDF stream")
          return
        }
        input.use { src ->
          FileOutputStream(destination.fileDescriptor).use { dst ->
            src.copyTo(dst)
          }
        }
        if (cancellationSignal?.isCanceled == true) {
          callback.onWriteCancelled()
        } else {
          callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        }
      } catch (e: Exception) {
        callback.onWriteFailed(e.message ?: "Print failed")
      }
    }
  }

  private class VisualPagesPrintAdapter(
    private val context: Context,
    private val jobName: String,
    private val pages: List<VisualPageSource>,
  ) : PrintDocumentAdapter() {
    private var printAttrs: PrintAttributes? = null

    override fun onLayout(
      oldAttributes: PrintAttributes?,
      newAttributes: PrintAttributes,
      cancellationSignal: CancellationSignal?,
      callback: LayoutResultCallback,
      extras: Bundle?,
    ) {
      printAttrs = newAttributes
      if (cancellationSignal?.isCanceled == true) {
        callback.onLayoutCancelled()
        return
      }
      val info =
        PrintDocumentInfo.Builder(jobName)
          .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
          .setPageCount(pages.size.coerceAtLeast(1))
          .build()
      callback.onLayoutFinished(info, true)
    }

    override fun onWrite(
      pageRanges: Array<out PageRange>,
      destination: ParcelFileDescriptor,
      cancellationSignal: CancellationSignal?,
      callback: WriteResultCallback,
    ) {
      val attrs = printAttrs ?: PrintAttributes.Builder().build()
      val pdfDoc = PrintedPdfDocument(context, attrs)
      try {
        for (i in pages.indices) {
          if (cancellationSignal?.isCanceled == true) {
            callback.onWriteCancelled()
            pdfDoc.close()
            return
          }
          if (!isPageInRanges(i, pageRanges)) continue
          val pdfPage = pdfDoc.startPage(i)
          val canvas = pdfPage.canvas
          val src = pages[i]
          val scale =
            min(
              canvas.width.toFloat() / src.width.coerceAtLeast(1),
              canvas.height.toFloat() / src.height.coerceAtLeast(1),
            )
          val dx = (canvas.width - src.width * scale) / 2f
          val dy = (canvas.height - src.height * scale) / 2f
          canvas.save()
          canvas.translate(dx, dy)
          canvas.scale(scale, scale)
          when (src) {
            is VisualPageSource.WordPage -> PageCanvasRenderer.drawDocumentPage(canvas, src.page)
            is VisualPageSource.SlidePage ->
              PageCanvasRenderer.drawSlide(canvas, src.slide, src.totalSlides)
            is VisualPageSource.OfdPageSource ->
              PageCanvasRenderer.drawOfdPage(canvas, src.page, src.width.toFloat())
          }
          canvas.restore()
          pdfDoc.finishPage(pdfPage)
        }
        FileOutputStream(destination.fileDescriptor).use { out -> pdfDoc.writeTo(out) }
        callback.onWriteFinished(pageRanges)
      } catch (e: Exception) {
        callback.onWriteFailed(e.message ?: "Print failed")
      } finally {
        pdfDoc.close()
      }
    }
  }

  private class SpreadsheetPrintAdapter(
    private val context: Context,
    private val jobName: String,
    private val workbook: ParsedSpreadsheet,
  ) : PrintDocumentAdapter() {
    private var printAttrs: PrintAttributes? = null

    override fun onLayout(
      oldAttributes: PrintAttributes?,
      newAttributes: PrintAttributes,
      cancellationSignal: CancellationSignal?,
      callback: LayoutResultCallback,
      extras: Bundle?,
    ) {
      printAttrs = newAttributes
      if (cancellationSignal?.isCanceled == true) {
        callback.onLayoutCancelled()
        return
      }
      val info =
        PrintDocumentInfo.Builder(jobName)
          .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
          .setPageCount(workbook.sheets.size.coerceAtLeast(1))
          .build()
      callback.onLayoutFinished(info, true)
    }

    override fun onWrite(
      pageRanges: Array<out PageRange>,
      destination: ParcelFileDescriptor,
      cancellationSignal: CancellationSignal?,
      callback: WriteResultCallback,
    ) {
      val attrs = printAttrs ?: PrintAttributes.Builder().build()
      val pdfDoc = PrintedPdfDocument(context, attrs)
      try {
        workbook.sheets.forEachIndexed { idx, sheet ->
          if (cancellationSignal?.isCanceled == true) {
            callback.onWriteCancelled()
            pdfDoc.close()
            return
          }
          val page: PdfDocument.Page = pdfDoc.startPage(idx)
          drawSpreadsheetPage(page.canvas, sheet)
          pdfDoc.finishPage(page)
        }
        FileOutputStream(destination.fileDescriptor).use { out -> pdfDoc.writeTo(out) }
        callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
      } catch (e: Exception) {
        callback.onWriteFailed(e.message ?: "Print failed")
      } finally {
        pdfDoc.close()
      }
    }

    private fun drawSpreadsheetPage(canvas: Canvas, sheet: SpreadsheetSheet) {
      canvas.drawColor(Color.WHITE)
      val margin = 32f
      val titlePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
          color = Color.BLACK
          textSize = 14f
          isFakeBoldText = true
        }
      canvas.drawText(sheet.name, margin, margin + 10f, titlePaint)

      val cols = sheet.columnCount.coerceIn(1, 10)
      val colW = (canvas.width - margin * 2) / cols
      val rowH = 20f
      val borderPaint =
        Paint().apply {
          color = Color.LTGRAY
          style = Paint.Style.STROKE
          strokeWidth = 0.8f
        }
      val textPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
          color = Color.BLACK
          textSize = 9f
        }

      var y = margin + 22f
      for (row in sheet.rows) {
        if (y + rowH > canvas.height - margin) break
        for (c in 0 until cols) {
          val x = margin + c * colW
          val rect = RectF(x, y, x + colW, y + rowH)
          canvas.drawRect(rect, borderPaint)
          val txt = row.getOrElse(c) { "" }
          if (txt.isNotEmpty()) {
            val l =
              StaticLayout.Builder.obtain(txt, 0, txt.length, textPaint, (colW - 6f).toInt().coerceAtLeast(8))
                .setMaxLines(1)
                .build()
            canvas.save()
            canvas.translate(x + 3f, y + 4f)
            l.draw(canvas)
            canvas.restore()
          }
        }
        y += rowH
      }
    }
  }

  private fun isPageInRanges(pageIndex: Int, ranges: Array<out PageRange>): Boolean {
    for (r in ranges) {
      if (pageIndex >= r.start && pageIndex <= r.end) return true
    }
    return false
  }
}

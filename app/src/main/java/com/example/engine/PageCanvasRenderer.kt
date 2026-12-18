package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import kotlin.math.max
import kotlin.math.min

/**
 * Renders parsed documents (Word/RTF/ODT/TXT, Presentations, OFD, and Spreadsheet previews)
 * onto crisp white paper Bitmaps or PrintDocument Canvases.
 */
object PageCanvasRenderer {

  const val A4_WIDTH = 1080
  const val A4_HEIGHT = 1528
  const val SLIDE_WIDTH = 1280
  const val SLIDE_HEIGHT = 720

  sealed interface DrawablePage {
    val width: Int
    val height: Int
  }

  data class DocumentPage(
    val items: List<PageElement>,
    override val width: Int = A4_WIDTH,
    override val height: Int = A4_HEIGHT,
  ) : DrawablePage

  sealed interface PageElement {
    data class TextLayoutElement(
      val x: Float,
      val y: Float,
      val layout: StaticLayout,
    ) : PageElement

    data class TableElement(
      val x: Float,
      val y: Float,
      val width: Float,
      val rows: List<List<String>>,
      val rowHeights: List<Float>,
      val colWidth: Float,
    ) : PageElement

    data class ImageElement(
      val rect: RectF,
      val bitmap: Bitmap,
    ) : PageElement
  }

  fun paginateWordBlocks(
    blocks: List<DocBlock>,
    monospace: Boolean = false,
  ): List<DocumentPage> {
    val pageW = A4_WIDTH
    val pageH = A4_HEIGHT
    val marginX = 76f
    val marginTop = 84f
    val marginBottom = 84f
    val contentW = (pageW - marginX * 2).toInt()

    val pages = ArrayList<DocumentPage>()
    var currentElements = ArrayList<PageElement>()
    var curY = marginTop

    fun commitPage() {
      pages.add(DocumentPage(currentElements.toList(), pageW, pageH))
      currentElements = ArrayList()
      curY = marginTop
    }

    val baseTypeface = if (monospace) Typeface.MONOSPACE else Typeface.SANS_SERIF

    for (block in blocks) {
      when (block) {
        is DocBlock.PageBreak -> {
          if (currentElements.isNotEmpty()) commitPage()
        }
        is DocBlock.Paragraph -> {
          val textSize =
            when (block.headingLevel) {
              1 -> 44f
              2 -> 36f
              3 -> 30f
              else -> if (monospace) 24f else 27f
            }
          val paint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
              color = Color.rgb(24, 24, 27)
              this.textSize = textSize
              typeface = baseTypeface
              if (block.headingLevel > 0) isFakeBoldText = true
            }

          val ssb = SpannableStringBuilder()
          if (block.isBullet) ssb.append("•  ")
          for (span in block.spans) {
            val start = ssb.length
            ssb.append(span.text)
            val end = ssb.length
            if (span.bold && span.italic) {
              ssb.setSpan(StyleSpan(Typeface.BOLD_ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (span.bold) {
              ssb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (span.italic) {
              ssb.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (span.underline) {
              ssb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
          }
          if (ssb.isEmpty()) ssb.append(" ")

          val alignment =
            when (block.align) {
              TextAlignMode.CENTER -> Layout.Alignment.ALIGN_CENTER
              TextAlignMode.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
              TextAlignMode.LEFT -> Layout.Alignment.ALIGN_NORMAL
            }

          val layout =
            StaticLayout.Builder.obtain(ssb, 0, ssb.length, paint, contentW)
              .setAlignment(alignment)
              .setLineSpacing(4f, 1.25f)
              .build()

          val blockH = layout.height.toFloat()
          if (curY + blockH > pageH - marginBottom && currentElements.isNotEmpty()) {
            commitPage()
          }
          currentElements.add(PageElement.TextLayoutElement(marginX, curY, layout))
          val gap =
            when {
              block.headingLevel > 0 -> 18f
              monospace -> 4f
              else -> 14f
            }
          curY += blockH + gap
        }
        is DocBlock.Table -> {
          if (block.rows.isEmpty()) continue
          val cols = (block.rows.maxOfOrNull { it.size } ?: 1).coerceIn(1, 10)
          val colW = contentW.toFloat() / cols
          val cellPaint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
              color = Color.rgb(30, 30, 35)
              textSize = 22f
              typeface = Typeface.SANS_SERIF
            }
          val rowHeights =
            block.rows.map { row ->
              var maxH = 44f
              for (c in 0 until cols) {
                val txt = row.getOrElse(c) { "" }
                val l =
                  StaticLayout.Builder.obtain(txt, 0, txt.length, cellPaint, (colW - 16f).toInt().coerceAtLeast(24))
                    .build()
                maxH = max(maxH, l.height + 16f)
              }
              maxH
            }
          val totalH = rowHeights.sum()
          if (curY + min(totalH, 320f) > pageH - marginBottom && currentElements.isNotEmpty()) {
            commitPage()
          }
          // Split large tables cleanly across pages if needed
          var startIdx = 0
          while (startIdx < block.rows.size) {
            var accH = 0f
            var endIdx = startIdx
            val availH = pageH - marginBottom - curY
            while (endIdx < block.rows.size) {
              val rh = rowHeights[endIdx]
              if (accH + rh > availH && endIdx > startIdx) break
              accH += rh
              endIdx++
            }
            val sliceRows = block.rows.subList(startIdx, endIdx)
            val sliceHeights = rowHeights.subList(startIdx, endIdx)
            currentElements.add(
              PageElement.TableElement(marginX, curY, contentW.toFloat(), sliceRows, sliceHeights, colW),
            )
            curY += accH + 16f
            startIdx = endIdx
            if (startIdx < block.rows.size) commitPage()
          }
        }
        is DocBlock.EmbeddedImage -> {
          val bmp =
            runCatching { BitmapFactory.decodeByteArray(block.bytes, 0, block.bytes.size) }
              .getOrNull() ?: continue
          val maxW = contentW.toFloat()
          val maxH = (pageH - marginTop - marginBottom) * 0.65f
          val scale = min(maxW / bmp.width.coerceAtLeast(1), maxH / bmp.height.coerceAtLeast(1)).coerceAtMost(2f)
          val drawW = bmp.width * scale
          val drawH = bmp.height * scale
          if (curY + drawH > pageH - marginBottom && currentElements.isNotEmpty()) {
            commitPage()
          }
          val left = marginX + (contentW - drawW) / 2f
          currentElements.add(
            PageElement.ImageElement(RectF(left, curY, left + drawW, curY + drawH), bmp),
          )
          curY += drawH + 16f
        }
      }
    }

    if (currentElements.isNotEmpty() || pages.isEmpty()) {
      pages.add(DocumentPage(currentElements.toList(), pageW, pageH))
    }
    return pages
  }

  fun drawDocumentPage(canvas: Canvas, page: DocumentPage) {
    canvas.drawColor(Color.WHITE)
    val borderPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(205, 210, 218)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
      }
    val headerFillPaint =
      Paint().apply {
        color = Color.rgb(241, 245, 249)
        style = Paint.Style.FILL
      }
    val cellTextPaint =
      TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(30, 30, 35)
        textSize = 22f
      }

    for (el in page.items) {
      when (el) {
        is PageElement.TextLayoutElement -> {
          canvas.save()
          canvas.translate(el.x, el.y)
          el.layout.draw(canvas)
          canvas.restore()
        }
        is PageElement.TableElement -> {
          var y = el.y
          el.rows.forEachIndexed { rIdx, row ->
            val rh = el.rowHeights[rIdx]
            val cols = (el.width / el.colWidth).toInt().coerceAtLeast(1)
            for (c in 0 until cols) {
              val x = el.x + c * el.colWidth
              val rect = RectF(x, y, x + el.colWidth, y + rh)
              if (rIdx == 0) canvas.drawRect(rect, headerFillPaint)
              canvas.drawRect(rect, borderPaint)
              val txt = row.getOrElse(c) { "" }
              if (txt.isNotEmpty()) {
                val layout =
                  StaticLayout.Builder.obtain(
                    txt,
                    0,
                    txt.length,
                    cellTextPaint,
                    (el.colWidth - 16f).toInt().coerceAtLeast(16),
                  ).build()
                canvas.save()
                canvas.translate(x + 8f, y + 8f)
                layout.draw(canvas)
                canvas.restore()
              }
            }
            y += rh
          }
        }
        is PageElement.ImageElement -> {
          canvas.drawBitmap(el.bitmap, null, el.rect, Paint(Paint.FILTER_BITMAP_FLAG))
        }
      }
    }
  }

  fun renderDocumentPageBitmap(page: DocumentPage, targetWidth: Int = A4_WIDTH): Bitmap {
    val scale = targetWidth.toFloat() / page.width
    val w = targetWidth
    val h = (page.height * scale).toInt().coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.scale(scale, scale)
    drawDocumentPage(canvas, page)
    return bmp
  }

  fun drawSlide(canvas: Canvas, slide: SlideData, totalSlides: Int) {
    canvas.drawColor(Color.WHITE)

    // Top subtle accent bar
    val accentPaint = Paint().apply { color = Color.rgb(37, 99, 235) }
    canvas.drawRect(0f, 0f, SLIDE_WIDTH.toFloat(), 14f, accentPaint)

    // Subtle footer rule
    val rulePaint =
      Paint().apply {
        color = Color.rgb(226, 232, 240)
        strokeWidth = 2f
      }
    canvas.drawLine(64f, SLIDE_HEIGHT - 56f, SLIDE_WIDTH - 64f, SLIDE_HEIGHT - 56f, rulePaint)

    // Slide number
    val footerPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(100, 116, 139)
        textSize = 20f
      }
    canvas.drawText("${slide.index + 1} / $totalSlides", SLIDE_WIDTH - 140f, SLIDE_HEIGHT - 24f, footerPaint)

    // Title
    val titlePaint =
      TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(15, 23, 42)
        textSize = 44f
        isFakeBoldText = true
      }
    val titleLayout =
      StaticLayout.Builder.obtain(slide.title, 0, slide.title.length, titlePaint, SLIDE_WIDTH - 128)
        .build()
    canvas.save()
    canvas.translate(64f, 54f)
    titleLayout.draw(canvas)
    canvas.restore()

    var curY = 74f + titleLayout.height

    val hasImages = slide.images.isNotEmpty()
    val textWidth = if (hasImages) ((SLIDE_WIDTH - 160) * 0.58f).toInt() else (SLIDE_WIDTH - 128)
    val bodyPaint =
      TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(51, 65, 85)
        textSize = 28f
      }

    for (line in slide.bodyLines) {
      if (curY > SLIDE_HEIGHT - 84f) break
      val formatted = "•  $line"
      val layout =
        StaticLayout.Builder.obtain(formatted, 0, formatted.length, bodyPaint, textWidth)
          .setLineSpacing(2f, 1.2f)
          .build()
      canvas.save()
      canvas.translate(64f, curY)
      layout.draw(canvas)
      canvas.restore()
      curY += layout.height + 14f
    }

    if (hasImages) {
      val imgBytes = slide.images.first()
      val bmp = runCatching { BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size) }.getOrNull()
      if (bmp != null) {
        val boxLeft = 64f + textWidth + 32f
        val boxTop = 74f + titleLayout.height
        val boxW = SLIDE_WIDTH - 64f - boxLeft
        val boxH = SLIDE_HEIGHT - 80f - boxTop
        val scale = min(boxW / bmp.width.coerceAtLeast(1), boxH / bmp.height.coerceAtLeast(1))
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val dst =
          RectF(
            boxLeft + (boxW - dw) / 2f,
            boxTop + (boxH - dh) / 2f,
            boxLeft + (boxW + dw) / 2f,
            boxTop + (boxH + dh) / 2f,
          )
        canvas.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
      }
    }
  }

  fun renderSlideBitmap(slide: SlideData, totalSlides: Int, targetWidth: Int = SLIDE_WIDTH): Bitmap {
    val scale = targetWidth.toFloat() / SLIDE_WIDTH
    val h = (SLIDE_HEIGHT * scale).toInt().coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(targetWidth, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.scale(scale, scale)
    drawSlide(canvas, slide, totalSlides)
    return bmp
  }

  fun drawOfdPage(canvas: Canvas, page: OfdPage, targetWidth: Float) {
    canvas.drawColor(Color.WHITE)
    val pxPerMm = targetWidth / page.widthMm.coerceAtLeast(1f)

    for (img in page.images) {
      val bmp =
        runCatching { BitmapFactory.decodeByteArray(img.bytes, 0, img.bytes.size) }.getOrNull()
          ?: continue
      val dst =
        RectF(
          img.xMm * pxPerMm,
          img.yMm * pxPerMm,
          (img.xMm + img.wMm) * pxPerMm,
          (img.yMm + img.hMm) * pxPerMm,
        )
      canvas.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
    }

    val rectPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    for (r in page.rects) {
      val rectF =
        RectF(
          r.xMm * pxPerMm,
          r.yMm * pxPerMm,
          (r.xMm + r.wMm) * pxPerMm,
          (r.yMm + r.hMm) * pxPerMm,
        )
      if (r.fill) {
        rectPaint.style = Paint.Style.FILL
        rectPaint.color = r.colorArgb
        canvas.drawRect(rectF, rectPaint)
      }
      if (r.stroke) {
        rectPaint.style = Paint.Style.STROKE
        rectPaint.strokeWidth = max(1f, 0.35f * pxPerMm)
        rectPaint.color = r.colorArgb
        canvas.drawRect(rectF, rectPaint)
      }
    }

    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    for (t in page.texts) {
      textPaint.color = t.colorArgb
      textPaint.textSize = (t.fontSizeMm * pxPerMm).coerceIn(8f, 180f)
      canvas.drawText(t.text, t.xMm * pxPerMm, t.yMm * pxPerMm, textPaint)
    }
  }

  fun renderOfdPageBitmap(page: OfdPage, targetWidth: Int = A4_WIDTH): Bitmap {
    val ratio = page.heightMm / page.widthMm.coerceAtLeast(1f)
    val h = (targetWidth * ratio).toInt().coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(targetWidth, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawOfdPage(canvas, page, targetWidth.toFloat())
    return bmp
  }

  fun renderSpreadsheetThumbnail(sheet: SpreadsheetSheet, width: Int = 220, height: Int = 270): Bitmap {
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.drawColor(Color.WHITE)

    val cols = sheet.columnCount.coerceIn(2, 6)
    val rowsToShow = min(sheet.rows.size, 14).coerceAtLeast(6)
    val pad = 12f
    val usableW = width - pad * 2
    val usableH = height - pad * 2
    val colW = usableW / cols
    val rowH = (usableH / rowsToShow).coerceAtMost(22f)

    val headerPaint = Paint().apply { color = Color.rgb(226, 232, 240) }
    val gridPaint =
      Paint().apply {
        color = Color.rgb(203, 213, 225)
        style = Paint.Style.STROKE
        strokeWidth = 1f
      }
    val textPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(30, 41, 59)
        textSize = 9.5f
      }

    // Header row fill
    canvas.drawRect(pad, pad, pad + usableW, pad + rowH, headerPaint)

    for (r in 0 until rowsToShow) {
      val y = pad + r * rowH
      val rowValues = sheet.rows.getOrNull(r)
      for (c in 0 until cols) {
        val x = pad + c * colW
        val rect = RectF(x, y, x + colW, y + rowH)
        canvas.drawRect(rect, gridPaint)
        val cell = rowValues?.getOrNull(c)?.take(8) ?: ""
        if (cell.isNotEmpty()) {
          val bounds = Rect()
          textPaint.getTextBounds(cell, 0, cell.length, bounds)
          canvas.save()
          canvas.clipRect(rect)
          canvas.drawText(cell, x + 3f, y + rowH * 0.72f, textPaint)
          canvas.restore()
        }
      }
    }
    return bmp
  }
}

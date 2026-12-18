package com.example.engine

import android.util.Xml
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import org.xmlpull.v1.XmlPullParser

data class StyledSpan(
  val text: String,
  val bold: Boolean = false,
  val italic: Boolean = false,
  val underline: Boolean = false,
)

enum class TextAlignMode {
  LEFT,
  CENTER,
  RIGHT,
}

sealed interface DocBlock {
  data class Paragraph(
    val spans: List<StyledSpan>,
    val headingLevel: Int = 0, // 0 = body, 1..3 = headings
    val isBullet: Boolean = false,
    val align: TextAlignMode = TextAlignMode.LEFT,
  ) : DocBlock

  data class Table(
    val rows: List<List<String>>,
  ) : DocBlock

  data class EmbeddedImage(
    val bytes: ByteArray,
  ) : DocBlock

  data object PageBreak : DocBlock
}

data class SlideElement(
  val textLines: List<String>,
  val isTitle: Boolean = false,
  val yRatio: Float = 0f,
)

data class SlideData(
  val index: Int,
  val title: String,
  val bodyLines: List<String>,
  val tables: List<List<List<String>>> = emptyList(),
  val images: List<ByteArray> = emptyList(),
)

data class OfdTextItem(
  val xMm: Float,
  val yMm: Float,
  val wMm: Float,
  val hMm: Float,
  val fontSizeMm: Float,
  val text: String,
  val colorArgb: Int = 0xFF111111.toInt(),
)

data class OfdRectItem(
  val xMm: Float,
  val yMm: Float,
  val wMm: Float,
  val hMm: Float,
  val stroke: Boolean = true,
  val fill: Boolean = false,
  val colorArgb: Int = 0xFF222222.toInt(),
)

data class OfdImageItem(
  val xMm: Float,
  val yMm: Float,
  val wMm: Float,
  val hMm: Float,
  val bytes: ByteArray,
)

data class OfdPage(
  val widthMm: Float,
  val heightMm: Float,
  val texts: List<OfdTextItem>,
  val rects: List<OfdRectItem>,
  val images: List<OfdImageItem>,
)

object DocumentContentParser {

  fun parseWordOrText(bytes: ByteArray, extension: String): List<DocBlock> {
    val isZip = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
    val head = bytes.copyOfRange(0, minOf(bytes.size, 64)).toString(Charsets.ISO_8859_1)
    return when {
      extension == "txt" -> parsePlainText(bytes)
      extension == "rtf" || head.trimStart().startsWith("{\\rtf") -> parseRtf(bytes)
      extension == "docx" && isZip -> parseDocx(bytes)
      extension == "odt" && isZip -> parseOdt(bytes)
      extension == "doc" && Ole2Reader.isOle2(bytes) -> parseLegacyDoc(bytes)
      isZip -> {
        val docx = parseDocx(bytes)
        if (docx.isNotEmpty()) docx else parseOdt(bytes)
      }
      Ole2Reader.isOle2(bytes) -> parseLegacyDoc(bytes)
      else -> parsePlainText(bytes)
    }
  }

  fun parsePresentation(bytes: ByteArray, extension: String): List<SlideData> {
    val isZip = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
    return when {
      extension == "pptx" && isZip -> parsePptx(bytes)
      extension == "odp" && isZip -> parseOdp(bytes)
      extension == "ppt" && Ole2Reader.isOle2(bytes) -> parseLegacyPpt(bytes)
      isZip -> {
        val pptx = parsePptx(bytes)
        if (pptx.isNotEmpty()) pptx else parseOdp(bytes)
      }
      Ole2Reader.isOle2(bytes) -> parseLegacyPpt(bytes)
      else -> listOf(SlideData(0, "Presentation", listOf(decodeTextSmart(bytes).take(1000))))
    }
  }

  fun parseOfd(bytes: ByteArray): List<OfdPage> {
    val entries = unzipEntries(bytes)
    if (entries.isEmpty()) return emptyList()

    // Locate Document.xml from OFD.xml or fallback Doc_0/Document.xml
    var docPath = "Doc_0/Document.xml"
    entries["OFD.xml"]?.let { ofdBytes ->
      val docRoot = extractFirstTagText(ofdBytes, "DocRoot")
      if (!docRoot.isNullOrBlank()) docPath = docRoot.trimStart('/')
    }
    val docDir = docPath.substringBeforeLast('/', "Doc_0")

    // Parse Document.xml for page size + Page BaseLocs + PublicRes / DocumentRes
    var pageWidthMm = 210f
    var pageHeightMm = 297f
    val pagePaths = ArrayList<String>()
    val resXmlPaths = ArrayList<String>()

    entries[docPath]?.let { docXml ->
      val parser = Xml.newPullParser()
      parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
      parser.setInput(ByteArrayInputStream(docXml), "UTF-8")
      var inPhysicalBox = false
      var inPublicRes = false
      var inDocRes = false
      val buf = StringBuilder()
      var event = parser.eventType
      while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
          XmlPullParser.START_TAG -> {
            val tag = parser.name.substringAfter(':')
            when (tag) {
              "PhysicalBox" -> {
                inPhysicalBox = true
                buf.clear()
              }
              "PublicRes" -> {
                inPublicRes = true
                buf.clear()
              }
              "DocumentRes" -> {
                inDocRes = true
                buf.clear()
              }
              "Page" -> {
                val baseLoc = parser.getAttributeValue(null, "BaseLoc")
                if (!baseLoc.isNullOrBlank()) {
                  val full = resolvePath(docDir, baseLoc)
                  pagePaths.add(full)
                }
              }
            }
          }
          XmlPullParser.TEXT -> {
            if (inPhysicalBox || inPublicRes || inDocRes) buf.append(parser.text)
          }
          XmlPullParser.END_TAG -> {
            val tag = parser.name.substringAfter(':')
            when (tag) {
              "PhysicalBox" -> {
                inPhysicalBox = false
                val nums = buf.toString().trim().split(Regex("\\s+")).mapNotNull { it.toFloatOrNull() }
                if (nums.size >= 4) {
                  pageWidthMm = nums[2].coerceIn(50f, 600f)
                  pageHeightMm = nums[3].coerceIn(50f, 900f)
                }
              }
              "PublicRes" -> {
                inPublicRes = false
                resXmlPaths.add(resolvePath(docDir, buf.toString().trim()))
              }
              "DocumentRes" -> {
                inDocRes = false
                resXmlPaths.add(resolvePath(docDir, buf.toString().trim()))
              }
            }
          }
        }
        event = parser.next()
      }
    }

    if (pagePaths.isEmpty()) {
      entries.keys
        .filter { it.endsWith("Content.xml", ignoreCase = true) }
        .sorted()
        .forEach { pagePaths.add(it) }
    }

    // Map MultiMedia ID -> resource bytes
    val mediaById = HashMap<String, ByteArray>()
    for (resPath in resXmlPaths) {
      val resBytes = entries[resPath] ?: continue
      val resDir = resPath.substringBeforeLast('/', docDir)
      val baseLoc = extractAttribute(resBytes, "Res", "BaseLoc") ?: "Res"
      val mediaDir = resolvePath(resDir, baseLoc)
      val parser = Xml.newPullParser()
      parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
      parser.setInput(ByteArrayInputStream(resBytes), "UTF-8")
      var curId: String? = null
      var inMediaFile = false
      val buf = StringBuilder()
      var event = parser.eventType
      while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
          XmlPullParser.START_TAG -> {
            val tag = parser.name.substringAfter(':')
            if (tag == "MultiMedia") curId = parser.getAttributeValue(null, "ID")
            else if (tag == "MediaFile" && curId != null) {
              inMediaFile = true
              buf.clear()
            }
          }
          XmlPullParser.TEXT -> if (inMediaFile) buf.append(parser.text)
          XmlPullParser.END_TAG -> {
            val tag = parser.name.substringAfter(':')
            if (tag == "MediaFile") {
              inMediaFile = false
              val filePath = resolvePath(mediaDir, buf.toString().trim())
              val data = entries[filePath]
              if (curId != null && data != null) mediaById[curId] = data
            } else if (tag == "MultiMedia") curId = null
          }
        }
        event = parser.next()
      }
    }

    return pagePaths.mapNotNull { path ->
      val pageXml = entries[path] ?: return@mapNotNull null
      parseOfdPageXml(pageXml, pageWidthMm, pageHeightMm, mediaById)
    }
  }

  private fun parseOfdPageXml(
    xmlBytes: ByteArray,
    defaultW: Float,
    defaultH: Float,
    mediaById: Map<String, ByteArray>,
  ): OfdPage {
    var w = defaultW
    var h = defaultH
    val texts = ArrayList<OfdTextItem>()
    val rects = ArrayList<OfdRectItem>()
    val images = ArrayList<OfdImageItem>()

    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

    var inPhysicalBox = false
    val boxBuf = StringBuilder()
    var objBound = FloatArray(4)
    var curFontSize = 3.8f
    var curTextX = 0f
    var curTextY = 0f
    var inTextCode = false
    val textBuf = StringBuilder()
    var curImageResId: String? = null
    var curStroke = true
    var curFill = false

    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "PhysicalBox" -> {
              inPhysicalBox = true
              boxBuf.clear()
            }
            "TextObject" -> {
              objBound = parseBoundary(parser.getAttributeValue(null, "Boundary"))
              curFontSize = parser.getAttributeValue(null, "Size")?.toFloatOrNull() ?: 3.8f
            }
            "TextCode" -> {
              inTextCode = true
              textBuf.clear()
              curTextX = parser.getAttributeValue(null, "X")?.toFloatOrNull() ?: 0f
              curTextY = parser.getAttributeValue(null, "Y")?.toFloatOrNull() ?: curFontSize
            }
            "PathObject" -> {
              val b = parseBoundary(parser.getAttributeValue(null, "Boundary"))
              curStroke = parser.getAttributeValue(null, "Stroke") != "false"
              curFill = parser.getAttributeValue(null, "Fill") == "true"
              if (b[2] > 0f || b[3] > 0f) {
                rects.add(OfdRectItem(b[0], b[1], b[2], b[3], curStroke, curFill))
              }
            }
            "ImageObject" -> {
              val b = parseBoundary(parser.getAttributeValue(null, "Boundary"))
              curImageResId = parser.getAttributeValue(null, "ResourceID")
              val imgBytes = curImageResId?.let { mediaById[it] }
              if (imgBytes != null && b[2] > 0f && b[3] > 0f) {
                images.add(OfdImageItem(b[0], b[1], b[2], b[3], imgBytes))
              }
            }
          }
        }
        XmlPullParser.TEXT -> {
          if (inPhysicalBox) boxBuf.append(parser.text)
          if (inTextCode) textBuf.append(parser.text)
        }
        XmlPullParser.END_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "PhysicalBox" -> {
              inPhysicalBox = false
              val nums = boxBuf.toString().trim().split(Regex("\\s+")).mapNotNull { it.toFloatOrNull() }
              if (nums.size >= 4) {
                w = nums[2].coerceIn(50f, 600f)
                h = nums[3].coerceIn(50f, 900f)
              }
            }
            "TextCode" -> {
              inTextCode = false
              val txt = textBuf.toString()
              if (txt.isNotBlank()) {
                texts.add(
                  OfdTextItem(
                    xMm = objBound[0] + curTextX,
                    yMm = objBound[1] + curTextY,
                    wMm = objBound[2],
                    hMm = objBound[3],
                    fontSizeMm = curFontSize,
                    text = txt,
                  ),
                )
              }
            }
          }
        }
      }
      event = parser.next()
    }
    return OfdPage(w, h, texts, rects, images)
  }

  private fun parseBoundary(attr: String?): FloatArray {
    if (attr.isNullOrBlank()) return floatArrayOf(0f, 0f, 0f, 0f)
    val parts = attr.trim().split(Regex("\\s+")).mapNotNull { it.toFloatOrNull() }
    return if (parts.size >= 4) floatArrayOf(parts[0], parts[1], parts[2], parts[3])
    else floatArrayOf(0f, 0f, 0f, 0f)
  }

  private fun parsePlainText(bytes: ByteArray): List<DocBlock> {
    val text = decodeTextSmart(bytes)
    if (text.isEmpty()) return listOf(DocBlock.Paragraph(listOf(StyledSpan("(Empty document)"))))
    return text.split('\n').map { line ->
      DocBlock.Paragraph(listOf(StyledSpan(line.trimEnd('\r'))))
    }
  }

  private fun decodeTextSmart(bytes: ByteArray): String {
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
      return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
      return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    }
    val start =
      if (bytes.size >= 3 &&
        bytes[0] == 0xEF.toByte() &&
        bytes[1] == 0xBB.toByte() &&
        bytes[2] == 0xBF.toByte()
      ) {
        3
      } else 0
    return String(bytes, start, bytes.size - start, Charsets.UTF_8)
  }

  private fun parseRtf(bytes: ByteArray): List<DocBlock> {
    val raw = String(bytes, Charset.forName("Windows-1252"))
    val blocks = ArrayList<DocBlock>()
    val curSpans = ArrayList<StyledSpan>()
    val curText = StringBuilder()

    data class RtfState(
      var bold: Boolean = false,
      var italic: Boolean = false,
      var underline: Boolean = false,
      var skipGroup: Boolean = false,
    )

    val stack = ArrayDeque<RtfState>()
    var state = RtfState()
    val skipDestinations =
      setOf(
        "fonttbl",
        "colortbl",
        "stylesheet",
        "info",
        "pict",
        "object",
        "header",
        "footer",
        "headerl",
        "headerr",
        "headerf",
        "footerl",
        "footerr",
        "footerf",
        "fldinst",
        "datafield",
        "themedata",
        "colorschememapping",
        "datastore",
        "latentstyles",
      )

    fun flushSpan() {
      if (curText.isNotEmpty()) {
        curSpans.add(StyledSpan(curText.toString(), state.bold, state.italic, state.underline))
        curText.clear()
      }
    }

    fun flushParagraph() {
      flushSpan()
      blocks.add(DocBlock.Paragraph(curSpans.toList()))
      curSpans.clear()
    }

    var i = 0
    val len = raw.length
    var ignorable = false
    while (i < len) {
      val ch = raw[i]
      when (ch) {
        '{' -> {
          flushSpan()
          stack.addLast(state.copy())
          ignorable = false
          i++
        }
        '}' -> {
          flushSpan()
          state = if (stack.isNotEmpty()) stack.removeLast() else RtfState()
          ignorable = false
          i++
        }
        '\\' -> {
          i++
          if (i >= len) break
          val next = raw[i]
          when {
            next == '*' -> {
              ignorable = true
              i++
            }
            next == '\'' && i + 2 < len -> {
              val hex = raw.substring(i + 1, i + 3).toIntOrNull(16)
              if (!state.skipGroup && hex != null) curText.append(hex.toChar())
              i += 3
            }
            next == '\\' || next == '{' || next == '}' -> {
              if (!state.skipGroup) curText.append(next)
              i++
            }
            next == '~' -> {
              if (!state.skipGroup) curText.append(' ')
              i++
            }
            next == '\n' || next == '\r' -> {
              if (!state.skipGroup) flushParagraph()
              i++
            }
            next.isLetter() -> {
              val start = i
              while (i < len && raw[i].isLetter()) i++
              val word = raw.substring(start, i)
              val paramStart = i
              if (i < len && (raw[i] == '-' || raw[i].isDigit())) {
                if (raw[i] == '-') i++
                while (i < len && raw[i].isDigit()) i++
              }
              val param = raw.substring(paramStart, i).toIntOrNull()
              if (i < len && raw[i] == ' ') i++

              if (ignorable || word in skipDestinations) {
                state.skipGroup = true
                ignorable = false
              } else if (!state.skipGroup) {
                when (word) {
                  "par", "line" -> flushParagraph()
                  "page" -> {
                    flushParagraph()
                    blocks.add(DocBlock.PageBreak)
                  }
                  "tab" -> curText.append("    ")
                  "b" -> {
                    flushSpan()
                    state.bold = param != 0
                  }
                  "i" -> {
                    flushSpan()
                    state.italic = param != 0
                  }
                  "ul" -> {
                    flushSpan()
                    state.underline = param != 0
                  }
                  "ulnone" -> {
                    flushSpan()
                    state.underline = false
                  }
                  "u" -> {
                    if (param != null) {
                      val code = if (param < 0) param + 65536 else param
                      curText.append(code.toChar())
                      if (i < len && raw[i] == '?') i++
                    }
                  }
                }
              }
            }
            else -> i++
          }
        }
        '\r', '\n' -> i++
        else -> {
          if (!state.skipGroup) curText.append(ch)
          i++
        }
      }
    }
    flushSpan()
    if (curSpans.isNotEmpty()) blocks.add(DocBlock.Paragraph(curSpans))
    return blocks.ifEmpty { listOf(DocBlock.Paragraph(listOf(StyledSpan("Empty RTF document")))) }
  }

  private fun parseDocx(bytes: ByteArray): List<DocBlock> {
    val entries = unzipEntries(bytes)
    val docXml = entries["word/document.xml"] ?: return emptyList()
    val rels = entries["word/_rels/document.xml.rels"]?.let { parseGenericRels(it, "word") } ?: emptyMap()

    val blocks = ArrayList<DocBlock>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(docXml), "UTF-8")

    var inParagraph = false
    var inRun = false
    var inText = false
    var inTable = false
    var inRow = false
    var inCell = false

    var curSpans = ArrayList<StyledSpan>()
    val curText = StringBuilder()
    var runBold = false
    var runItalic = false
    var runUnderline = false
    var headingLevel = 0
    var isBullet = false
    var align = TextAlignMode.LEFT

    var tableRows = ArrayList<List<String>>()
    var curRowCells = ArrayList<String>()
    val cellBuf = StringBuilder()

    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "tbl" -> {
              inTable = true
              tableRows = ArrayList()
            }
            "tr" -> if (inTable) {
              inRow = true
              curRowCells = ArrayList()
            }
            "tc" -> if (inRow) {
              inCell = true
              cellBuf.clear()
            }
            "p" -> {
              inParagraph = true
              curSpans = ArrayList()
              headingLevel = 0
              isBullet = false
              align = TextAlignMode.LEFT
            }
            "pStyle" -> if (inParagraph) {
              val v = parser.getAttributeValue(null, "w:val")
                ?: parser.getAttributeValue(null, "val")
                ?: ""
              headingLevel =
                when {
                  v.contains("Title", true) || v.endsWith("1") && v.contains("Heading", true) -> 1
                  v.endsWith("2") && v.contains("Heading", true) -> 2
                  v.contains("Heading", true) -> 3
                  else -> headingLevel
                }
            }
            "numPr" -> if (inParagraph) isBullet = true
            "jc" -> if (inParagraph) {
              val v = parser.getAttributeValue(null, "w:val") ?: parser.getAttributeValue(null, "val")
              align =
                when (v) {
                  "center" -> TextAlignMode.CENTER
                  "right" -> TextAlignMode.RIGHT
                  else -> TextAlignMode.LEFT
                }
            }
            "r" -> if (inParagraph) {
              inRun = true
              runBold = false
              runItalic = false
              runUnderline = false
              curText.clear()
            }
            "b" -> if (inRun) {
              val v = parser.getAttributeValue(null, "w:val") ?: parser.getAttributeValue(null, "val")
              runBold = v != "0" && v != "false"
            }
            "i" -> if (inRun) {
              val v = parser.getAttributeValue(null, "w:val") ?: parser.getAttributeValue(null, "val")
              runItalic = v != "0" && v != "false"
            }
            "u" -> if (inRun) {
              val v = parser.getAttributeValue(null, "w:val") ?: parser.getAttributeValue(null, "val")
              runUnderline = v != "none"
            }
            "t" -> if (inRun) inText = true
            "tab" -> if (inRun) curText.append("    ")
            "br" -> {
              val type = parser.getAttributeValue(null, "w:type") ?: parser.getAttributeValue(null, "type")
              if (type == "page") {
                blocks.add(DocBlock.PageBreak)
              } else if (inRun) {
                curText.append('\n')
              }
            }
            "blip" -> {
              val rId =
                parser.getAttributeValue(null, "r:embed")
                  ?: parser.getAttributeValue(null, "embed")
              val target = rId?.let { rels[it] }
              val imgBytes = target?.let { entries[it] }
              if (imgBytes != null) {
                blocks.add(DocBlock.EmbeddedImage(imgBytes))
              }
            }
          }
        }
        XmlPullParser.TEXT -> {
          if (inText) {
            if (inCell) cellBuf.append(parser.text) else curText.append(parser.text)
          }
        }
        XmlPullParser.END_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "t" -> inText = false
            "r" -> if (inRun) {
              inRun = false
              if (curText.isNotEmpty() && !inCell) {
                curSpans.add(StyledSpan(curText.toString(), runBold, runItalic, runUnderline))
              }
              curText.clear()
            }
            "p" -> if (inParagraph) {
              inParagraph = false
              if (inCell) {
                if (cellBuf.isNotEmpty() && !cellBuf.endsWith("\n")) cellBuf.append(" ")
              } else {
                blocks.add(
                  DocBlock.Paragraph(
                    spans = curSpans.toList(),
                    headingLevel = headingLevel,
                    isBullet = isBullet,
                    align = align,
                  ),
                )
              }
            }
            "tc" -> if (inCell) {
              inCell = false
              curRowCells.add(cellBuf.toString().trim())
            }
            "tr" -> if (inRow) {
              inRow = false
              if (curRowCells.isNotEmpty()) tableRows.add(curRowCells.toList())
            }
            "tbl" -> if (inTable) {
              inTable = false
              if (tableRows.isNotEmpty()) blocks.add(DocBlock.Table(tableRows.toList()))
            }
          }
        }
      }
      event = parser.next()
    }
    return blocks
  }

  private fun parseOdt(bytes: ByteArray): List<DocBlock> {
    val entries = unzipEntries(bytes)
    val xml = entries["content.xml"] ?: return emptyList()
    val blocks = ArrayList<DocBlock>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xml), "UTF-8")

    var inP = false
    var headingLevel = 0
    var inTable = false
    var inRow = false
    var inCell = false
    val pBuf = StringBuilder()
    var tableRows = ArrayList<List<String>>()
    var curRow = ArrayList<String>()
    val cellBuf = StringBuilder()

    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "h" -> {
              inP = true
              pBuf.clear()
              headingLevel =
                (parser.getAttributeValue(null, "text:outline-level")?.toIntOrNull() ?: 1)
                  .coerceIn(1, 3)
            }
            "p" -> {
              inP = true
              pBuf.clear()
              headingLevel = 0
            }
            "table" -> {
              inTable = true
              tableRows = ArrayList()
            }
            "table-row" -> if (inTable) {
              inRow = true
              curRow = ArrayList()
            }
            "table-cell" -> if (inRow) {
              inCell = true
              cellBuf.clear()
            }
            "image" -> {
              val href = parser.getAttributeValue(null, "xlink:href")
                ?: parser.getAttributeValue(null, "href")
              val imgBytes = href?.let { entries[it.trimStart('/')] }
              if (imgBytes != null) blocks.add(DocBlock.EmbeddedImage(imgBytes))
            }
          }
        }
        XmlPullParser.TEXT -> {
          if (inP) {
            if (inCell) cellBuf.append(parser.text) else pBuf.append(parser.text)
          }
        }
        XmlPullParser.END_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "h", "p" -> if (inP) {
              inP = false
              if (inCell) {
                cellBuf.append(' ')
              } else {
                blocks.add(
                  DocBlock.Paragraph(
                    spans = listOf(StyledSpan(pBuf.toString(), bold = headingLevel > 0)),
                    headingLevel = headingLevel,
                  ),
                )
              }
            }
            "table-cell" -> if (inCell) {
              inCell = false
              curRow.add(cellBuf.toString().trim())
            }
            "table-row" -> if (inRow) {
              inRow = false
              if (curRow.isNotEmpty()) tableRows.add(curRow.toList())
            }
            "table" -> if (inTable) {
              inTable = false
              if (tableRows.isNotEmpty()) blocks.add(DocBlock.Table(tableRows.toList()))
            }
          }
        }
      }
      event = parser.next()
    }
    return blocks
  }

  private fun parseLegacyDoc(bytes: ByteArray): List<DocBlock> {
    val streams = Ole2Reader.readStreams(bytes)
    val wordDoc = streams["WordDocument"] ?: return parsePlainText(bytes)
    if (wordDoc.size < 512) return emptyList()

    val buf = ByteBuffer.wrap(wordDoc).order(ByteOrder.LITTLE_ENDIAN)
    val flags = buf.getShort(0x000A).toInt() and 0xFFFF
    val tableName = if ((flags and 0x0200) != 0) "1Table" else "0Table"
    val tableStream = streams[tableName]

    // Read FIB text length ccpText at 0x004C and CLX offset fcClx at 0x01A2, lcbClx at 0x01A6
    val ccpText = if (wordDoc.size > 0x50) buf.getInt(0x004C) else 0
    val fcClx = if (wordDoc.size > 0x01AA) buf.getInt(0x01A2) else 0
    val lcbClx = if (wordDoc.size > 0x01AA) buf.getInt(0x01A6) else 0

    val extracted = StringBuilder()
    if (tableStream != null && fcClx >= 0 && lcbClx > 0 && fcClx + lcbClx <= tableStream.size) {
      // Locate Pcdt (0x02) in CLX
      var p = fcClx
      val clxEnd = fcClx + lcbClx
      while (p < clxEnd) {
        val clxt = tableStream[p].toInt() and 0xFF
        if (clxt == 0x01 && p + 3 <= clxEnd) {
          val grpSize =
            ByteBuffer.wrap(tableStream, p + 1, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and
              0xFFFF
          p += 3 + grpSize
        } else if (clxt == 0x02 && p + 5 <= clxEnd) {
          val pcdtLen =
            ByteBuffer.wrap(tableStream, p + 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
          val plcStart = p + 5
          val plcEnd = (plcStart + pcdtLen).coerceAtMost(tableStream.size)
          val nPieces = ((plcEnd - plcStart) - 4) / 12
          val tb = ByteBuffer.wrap(tableStream).order(ByteOrder.LITTLE_ENDIAN)
          for (idx in 0 until nPieces.coerceIn(0, 20_000)) {
            val cpStart = tb.getInt(plcStart + idx * 4)
            val cpEnd = tb.getInt(plcStart + (idx + 1) * 4)
            val charLen = (cpEnd - cpStart).coerceAtLeast(0)
            val pcdOffset = plcStart + (nPieces + 1) * 4 + idx * 8
            if (pcdOffset + 8 > plcEnd) break
            val fcRaw = tb.getInt(pcdOffset + 2)
            val isCompressed = (fcRaw and 0x40000000) != 0
            val fc = if (isCompressed) (fcRaw and 0x3FFFFFFF) / 2 else fcRaw
            if (isCompressed) {
              if (fc >= 0 && fc + charLen <= wordDoc.size) {
                extracted.append(String(wordDoc, fc, charLen, Charset.forName("Windows-1252")))
              }
            } else {
              val byteLen = charLen * 2
              if (fc >= 0 && fc + byteLen <= wordDoc.size) {
                extracted.append(String(wordDoc, fc, byteLen, Charsets.UTF_16LE))
              }
            }
            if (ccpText > 0 && extracted.length >= ccpText) break
          }
          break
        } else break
      }
    }

    val finalText =
      if (extracted.isNotBlank()) {
        val clipped = if (ccpText in 1..extracted.length) extracted.substring(0, ccpText) else extracted.toString()
        clipped
      } else {
        // Fallback: scan readable UTF-16LE / ASCII runs from WordDocument
        extractReadableRuns(wordDoc)
      }

    return finalText
      .replace('\u0007', '\t')
      .split('\r', '\n')
      .map { line ->
        val clean = line.filter { it == '\t' || !it.isISOControl() }
        DocBlock.Paragraph(listOf(StyledSpan(clean)))
      }
  }

  private fun parsePptx(bytes: ByteArray): List<SlideData> {
    val entries = unzipEntries(bytes)
    val slideKeys =
      entries.keys
        .filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
        .sortedBy { it.substringAfter("slide").substringBefore(".xml").toIntOrNull() ?: 0 }

    return slideKeys.mapIndexed { idx, slidePath ->
      val slideXml = entries[slidePath] ?: return@mapIndexed SlideData(idx, "Slide ${idx + 1}", emptyList())
      val slideFile = slidePath.substringAfterLast('/')
      val relsPath = "ppt/slides/_rels/$slideFile.rels"
      val rels = entries[relsPath]?.let { parseGenericRels(it, "ppt/slides") } ?: emptyMap()

      val parser = Xml.newPullParser()
      parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
      parser.setInput(ByteArrayInputStream(slideXml), "UTF-8")

      var title = ""
      val bodyLines = ArrayList<String>()
      val images = ArrayList<ByteArray>()
      var isTitleShape = false
      var inParagraph = false
      val pBuf = StringBuilder()

      var event = parser.eventType
      while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
          XmlPullParser.START_TAG -> {
            val tag = parser.name.substringAfter(':')
            when (tag) {
              "sp" -> isTitleShape = false
              "ph" -> {
                val phType = parser.getAttributeValue(null, "type") ?: ""
                if (phType == "title" || phType == "ctrTitle") isTitleShape = true
              }
              "p" -> {
                inParagraph = true
                pBuf.clear()
              }
              "blip" -> {
                val rId =
                  parser.getAttributeValue(null, "r:embed")
                    ?: parser.getAttributeValue(null, "embed")
                val target = rId?.let { rels[it] }
                val img = target?.let { entries[it] }
                if (img != null) images.add(img)
              }
            }
          }
          XmlPullParser.TEXT -> {
            if (inParagraph) pBuf.append(parser.text)
          }
          XmlPullParser.END_TAG -> {
            val tag = parser.name.substringAfter(':')
            if (tag == "p" && inParagraph) {
              inParagraph = false
              val txt = pBuf.toString().trim()
              if (txt.isNotEmpty()) {
                if (isTitleShape && title.isEmpty()) title = txt else bodyLines.add(txt)
              }
            }
          }
        }
        event = parser.next()
      }

      if (title.isEmpty() && bodyLines.isNotEmpty()) {
        title = bodyLines.removeAt(0)
      }
      SlideData(
        index = idx,
        title = title.ifEmpty { "Slide ${idx + 1}" },
        bodyLines = bodyLines,
        images = images,
      )
    }
  }

  private fun parseOdp(bytes: ByteArray): List<SlideData> {
    val entries = unzipEntries(bytes)
    val xml = entries["content.xml"] ?: return emptyList()
    val slides = ArrayList<SlideData>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xml), "UTF-8")

    var inPage = false
    var inP = false
    val pBuf = StringBuilder()
    var lines = ArrayList<String>()
    var imgs = ArrayList<ByteArray>()
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "page" -> {
              inPage = true
              lines = ArrayList()
              imgs = ArrayList()
            }
            "p", "h" -> if (inPage) {
              inP = true
              pBuf.clear()
            }
            "image" -> if (inPage) {
              val href = parser.getAttributeValue(null, "xlink:href")
                ?: parser.getAttributeValue(null, "href")
              val img = href?.let { entries[it.trimStart('/')] }
              if (img != null) imgs.add(img)
            }
          }
        }
        XmlPullParser.TEXT -> if (inP) pBuf.append(parser.text)
        XmlPullParser.END_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "p", "h" -> if (inP) {
              inP = false
              val txt = pBuf.toString().trim()
              if (txt.isNotEmpty()) lines.add(txt)
            }
            "page" -> if (inPage) {
              inPage = false
              val title = lines.firstOrNull() ?: "Slide ${slides.size + 1}"
              val body = if (lines.size > 1) lines.drop(1) else emptyList()
              slides.add(SlideData(slides.size, title, body, images = imgs))
            }
          }
        }
      }
      event = parser.next()
    }
    return slides
  }

  private fun parseLegacyPpt(bytes: ByteArray): List<SlideData> {
    val streams = Ole2Reader.readStreams(bytes)
    val pptStream = streams["PowerPoint Document"] ?: return emptyList()
    val buf = ByteBuffer.wrap(pptStream).order(ByteOrder.LITTLE_ENDIAN)
    val slides = ArrayList<SlideData>()
    var currentLines = ArrayList<String>()

    var pos = 0
    while (pos + 8 <= pptStream.size) {
      val verInst = buf.getShort(pos).toInt() and 0xFFFF
      val recVer = verInst and 0x0F
      val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
      val recLen = buf.getInt(pos + 4)
      if (recLen < 0 || pos + 8 + recLen > pptStream.size) break

      if (recVer == 0x0F) {
        // Container record: if Slide (0x03EE), flush previous
        if (recType == 0x03EE && currentLines.isNotEmpty()) {
          slides.add(
            SlideData(
              slides.size,
              currentLines.first(),
              currentLines.drop(1),
            ),
          )
          currentLines = ArrayList()
        }
        pos += 8
      } else {
        when (recType) {
          0x0FA0 -> { // TextCharsAtom (UTF-16LE)
            val txt = String(pptStream, pos + 8, recLen, Charsets.UTF_16LE)
            txt.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
              currentLines.add(it)
            }
          }
          0x0FA8 -> { // TextBytesAtom (ISO-8859-1)
            val txt = String(pptStream, pos + 8, recLen, Charsets.ISO_8859_1)
            txt.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
              currentLines.add(it)
            }
          }
        }
        pos += 8 + recLen
      }
    }
    if (currentLines.isNotEmpty()) {
      slides.add(SlideData(slides.size, currentLines.first(), currentLines.drop(1)))
    }
    return slides.ifEmpty {
      listOf(SlideData(0, "PowerPoint Presentation", listOf("No text content extracted")))
    }
  }

  private fun extractReadableRuns(data: ByteArray): String {
    val sb = StringBuilder()
    var i = 0
    while (i < data.size) {
      val b = data[i].toInt() and 0xFF
      if (b in 0x20..0x7E || b == 0x0D || b == 0x0A || b == 0x09) {
        val start = i
        while (i < data.size) {
          val c = data[i].toInt() and 0xFF
          if (c in 0x20..0x7E || c == 0x0D || c == 0x0A || c == 0x09) i++ else break
        }
        if (i - start >= 6) {
          sb.append(String(data, start, i - start, Charsets.ISO_8859_1)).append('\n')
        }
      } else {
        i++
      }
    }
    return sb.toString()
  }

  private fun unzipEntries(bytes: ByteArray): Map<String, ByteArray> {
    val map = HashMap<String, ByteArray>()
    runCatching {
      ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
        var entry = zis.nextEntry
        while (entry != null) {
          if (!entry.isDirectory) {
            map[entry.name] = zis.readBytes()
          }
          entry = zis.nextEntry
        }
      }
    }
    return map
  }

  private fun parseGenericRels(xmlBytes: ByteArray, baseFolder: String): Map<String, String> {
    val map = HashMap<String, String>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      if (event == XmlPullParser.START_TAG && parser.name.substringAfter(':') == "Relationship") {
        val id = parser.getAttributeValue(null, "Id")
        val target = parser.getAttributeValue(null, "Target")
        if (id != null && target != null) {
          map[id] = resolvePath(baseFolder, target)
        }
      }
      event = parser.next()
    }
    return map
  }

  private fun resolvePath(baseDir: String, rel: String): String {
    val cleanRel = rel.trimStart('/')
    if (rel.startsWith("/")) return cleanRel
    val parts = baseDir.split('/').filter { it.isNotEmpty() }.toMutableList()
    for (seg in cleanRel.split('/')) {
      when (seg) {
        "", "." -> {}
        ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
        else -> parts.add(seg)
      }
    }
    return parts.joinToString("/")
  }

  private fun extractFirstTagText(xmlBytes: ByteArray, targetTag: String): String? {
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
    var inside = false
    val sb = StringBuilder()
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> if (parser.name.substringAfter(':') == targetTag) inside = true
        XmlPullParser.TEXT -> if (inside) sb.append(parser.text)
        XmlPullParser.END_TAG -> if (inside) return sb.toString()
      }
      event = parser.next()
    }
    return null
  }

  private fun extractAttribute(xmlBytes: ByteArray, targetTag: String, attr: String): String? {
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      if (event == XmlPullParser.START_TAG && parser.name.substringAfter(':') == targetTag) {
        return parser.getAttributeValue(null, attr)
      }
      event = parser.next()
    }
    return null
  }
}

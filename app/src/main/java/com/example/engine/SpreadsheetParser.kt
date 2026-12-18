package com.example.engine

import android.util.Xml
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.DecimalFormat
import java.util.zip.ZipInputStream
import kotlin.math.max
import org.xmlpull.v1.XmlPullParser

data class SpreadsheetSheet(
  val name: String,
  val rows: List<List<String>>,
  val columnCount: Int,
)

data class ParsedSpreadsheet(
  val sheets: List<SpreadsheetSheet>,
)

object SpreadsheetParser {

  fun parse(bytes: ByteArray, extension: String): ParsedSpreadsheet {
    // Check magic bytes to handle misnamed files cleanly
    val isZip = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
    return when {
      extension == "ods" && isZip -> parseOds(bytes)
      extension == "xlsx" && isZip -> parseXlsx(bytes)
      extension == "xls" && Ole2Reader.isOle2(bytes) -> parseXlsBiff8(bytes)
      isZip -> {
        val xlsx = parseXlsx(bytes)
        if (xlsx.sheets.isNotEmpty()) xlsx else parseOds(bytes)
      }
      Ole2Reader.isOle2(bytes) -> parseXlsBiff8(bytes)
      else -> parseCsvOrTextFallback(bytes)
    }
  }

  private fun parseXlsx(bytes: ByteArray): ParsedSpreadsheet {
    val entries = HashMap<String, ByteArray>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
      var entry = zis.nextEntry
      while (entry != null) {
        if (!entry.isDirectory) {
          entries[entry.name] = zis.readBytes()
        }
        entry = zis.nextEntry
      }
    }

    val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
    val rels = entries["xl/_rels/workbook.xml.rels"]?.let { parseRelationships(it) } ?: emptyMap()
    val sheetInfos = entries["xl/workbook.xml"]?.let { parseWorkbookSheets(it, rels) }
      ?: entries.keys
        .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
        .sorted()
        .mapIndexed { idx, path -> "Sheet ${idx + 1}" to path }

    val sheets =
      sheetInfos.mapNotNull { (name, path) ->
        val normalized = path.removePrefix("/")
        val xmlBytes =
          entries[normalized]
            ?: entries["xl/$normalized"]
            ?: entries[normalized.removePrefix("xl/")]
            ?: return@mapNotNull null
        parseWorksheetXml(name, xmlBytes, sharedStrings)
      }

    return ParsedSpreadsheet(
      sheets.ifEmpty { listOf(SpreadsheetSheet("Sheet 1", listOf(listOf("Empty workbook")), 1)) },
    )
  }

  private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
    val list = ArrayList<String>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

    var inSi = false
    var inT = false
    val sb = StringBuilder()
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> {
          val name = parser.name.substringAfter(':')
          if (name == "si") {
            inSi = true
            sb.clear()
          } else if (inSi && name == "t") {
            inT = true
          }
        }
        XmlPullParser.TEXT -> {
          if (inSi && inT) sb.append(parser.text)
        }
        XmlPullParser.END_TAG -> {
          val name = parser.name.substringAfter(':')
          if (name == "t") inT = false
          else if (name == "si") {
            inSi = false
            list.add(sb.toString())
          }
        }
      }
      event = parser.next()
    }
    return list
  }

  private fun parseRelationships(xmlBytes: ByteArray): Map<String, String> {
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
          val cleanTarget = if (target.startsWith("xl/")) target else "xl/${target.trimStart('/')}"
          map[id] = cleanTarget
        }
      }
      event = parser.next()
    }
    return map
  }

  private fun parseWorkbookSheets(
    xmlBytes: ByteArray,
    rels: Map<String, String>,
  ): List<Pair<String, String>> {
    val sheets = ArrayList<Pair<String, String>>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
    var event = parser.eventType
    var idx = 1
    while (event != XmlPullParser.END_DOCUMENT) {
      if (event == XmlPullParser.START_TAG && parser.name.substringAfter(':') == "sheet") {
        val name = parser.getAttributeValue(null, "name") ?: "Sheet $idx"
        val rId =
          parser.getAttributeValue(null, "r:id")
            ?: parser.getAttributeValue(null, "id")
        val target = (rId?.let { rels[it] }) ?: "xl/worksheets/sheet$idx.xml"
        sheets.add(name to target)
        idx++
      }
      event = parser.next()
    }
    return sheets
  }

  private fun parseWorksheetXml(
    sheetName: String,
    xmlBytes: ByteArray,
    sharedStrings: List<String>,
  ): SpreadsheetSheet {
    val rowsMap = sortedMapOf<Int, MutableMap<Int, String>>()
    var maxCol = 0

    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

    var currentRowIdx = 0
    var currentColIdx = 0
    var cellType: String? = null
    var inV = false
    var inIsT = false
    val textBuf = StringBuilder()

    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "row" -> {
              val rAttr = parser.getAttributeValue(null, "r")?.toIntOrNull()
              currentRowIdx = if (rAttr != null) (rAttr - 1).coerceAtLeast(0) else currentRowIdx
              currentColIdx = 0
            }
            "c" -> {
              val ref = parser.getAttributeValue(null, "r")
              if (ref != null) {
                val (r, c) = parseCellRef(ref)
                if (r >= 0) currentRowIdx = r
                if (c >= 0) currentColIdx = c
              }
              cellType = parser.getAttributeValue(null, "t")
              textBuf.clear()
            }
            "v" -> {
              inV = true
              textBuf.clear()
            }
            "t" -> {
              if (cellType == "inlineStr") {
                inIsT = true
              }
            }
          }
        }
        XmlPullParser.TEXT -> {
          if (inV || inIsT) {
            textBuf.append(parser.text)
          }
        }
        XmlPullParser.END_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "v" -> inV = false
            "t" -> inIsT = false
            "c" -> {
              val raw = textBuf.toString()
              val display =
                when (cellType) {
                  "s" -> {
                    val idx = raw.trim().toIntOrNull()
                    if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else raw
                  }
                  "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
                  "str", "inlineStr", "e" -> raw
                  else -> formatNumberString(raw)
                }
              if (display.isNotEmpty()) {
                val rowMap = rowsMap.getOrPut(currentRowIdx) { HashMap() }
                rowMap[currentColIdx] = display
                maxCol = max(maxCol, currentColIdx + 1)
              }
              currentColIdx++
              cellType = null
            }
            "row" -> currentRowIdx++
          }
        }
      }
      event = parser.next()
    }

    if (rowsMap.isEmpty()) {
      return SpreadsheetSheet(sheetName, listOf(listOf("")), 1)
    }
    val maxRow = rowsMap.keys.maxOrNull() ?: 0
    val colCount = max(maxCol, 1).coerceAtMost(64)
    val rowList = ArrayList<List<String>>((maxRow + 1).coerceAtMost(2000))
    for (r in 0..maxRow.coerceAtMost(1999)) {
      val map = rowsMap[r]
      val row = ArrayList<String>(colCount)
      for (c in 0 until colCount) {
        row.add(map?.get(c) ?: "")
      }
      rowList.add(row)
    }
    return SpreadsheetSheet(sheetName, rowList, colCount)
  }

  private fun parseCellRef(ref: String): Pair<Int, Int> {
    var col = 0
    var row = 0
    var inDigits = false
    for (ch in ref) {
      if (!inDigits && ch in 'A'..'Z') {
        col = col * 26 + (ch - 'A' + 1)
      } else if (!inDigits && ch in 'a'..'z') {
        col = col * 26 + (ch - 'a' + 1)
      } else if (ch in '0'..'9') {
        inDigits = true
        row = row * 10 + (ch - '0')
      }
    }
    return (row - 1) to (col - 1)
  }

  private fun parseOds(bytes: ByteArray): ParsedSpreadsheet {
    var contentXml: ByteArray? = null
    ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
      var entry = zis.nextEntry
      while (entry != null) {
        if (entry.name == "content.xml") {
          contentXml = zis.readBytes()
          break
        }
        entry = zis.nextEntry
      }
    }
    val xml = contentXml ?: return ParsedSpreadsheet(emptyList())
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xml), "UTF-8")

    val sheets = ArrayList<SpreadsheetSheet>()
    var currentSheetName = "Sheet 1"
    var currentRows = ArrayList<List<String>>()
    var currentRow = ArrayList<String>()
    var inTable = false
    var inRow = false
    var inCell = false
    var inP = false
    var repeatCols = 1
    var maxCols = 1
    val cellText = StringBuilder()

    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "table" -> {
              inTable = true
              currentSheetName = parser.getAttributeValue(null, "table:name")
                ?: parser.getAttributeValue(null, "name")
                ?: "Sheet ${sheets.size + 1}"
              currentRows = ArrayList()
              maxCols = 1
            }
            "table-row" -> if (inTable) {
              inRow = true
              currentRow = ArrayList()
            }
            "table-cell" -> if (inRow) {
              inCell = true
              cellText.clear()
              repeatCols =
                (parser.getAttributeValue(null, "table:number-columns-repeated")?.toIntOrNull()
                  ?: 1)
                  .coerceIn(1, 32)
            }
            "p" -> if (inCell) inP = true
          }
        }
        XmlPullParser.TEXT -> {
          if (inCell && inP) cellText.append(parser.text)
        }
        XmlPullParser.END_TAG -> {
          val tag = parser.name.substringAfter(':')
          when (tag) {
            "p" -> if (inCell) {
              inP = false
              cellText.append('\n')
            }
            "table-cell" -> if (inRow) {
              inCell = false
              val txt = cellText.toString().trim()
              val effectiveRepeat = if (txt.isEmpty() && repeatCols > 8) 1 else repeatCols
              repeat(effectiveRepeat) { currentRow.add(txt) }
            }
            "table-row" -> if (inTable) {
              inRow = false
              if (currentRow.any { it.isNotEmpty() } && currentRows.size < 2000) {
                while (currentRow.size > 1 && currentRow.last().isEmpty()) {
                  currentRow.removeAt(currentRow.lastIndex)
                }
                maxCols = max(maxCols, currentRow.size)
                currentRows.add(currentRow)
              }
            }
            "table" -> if (inTable) {
              inTable = false
              val normalized =
                currentRows.map { row ->
                  if (row.size >= maxCols) row else row + List(maxCols - row.size) { "" }
                }
              sheets.add(
                SpreadsheetSheet(
                  currentSheetName,
                  normalized.ifEmpty { listOf(listOf("")) },
                  maxCols,
                ),
              )
            }
          }
        }
      }
      event = parser.next()
    }
    return ParsedSpreadsheet(sheets)
  }

  private fun parseXlsBiff8(bytes: ByteArray): ParsedSpreadsheet {
    val streams = Ole2Reader.readStreams(bytes)
    val workbook = streams["Workbook"] ?: streams["Book"] ?: return parseCsvOrTextFallback(bytes)
    val buf = ByteBuffer.wrap(workbook).order(ByteOrder.LITTLE_ENDIAN)

    val sheetEntries = ArrayList<Pair<String, Int>>()
    val sharedStrings = ArrayList<String>()

    // Scan Workbook globals first for BOUNDSHEET (0x0085) and SST (0x00FC)
    var pos = 0
    while (pos + 4 <= workbook.size) {
      val recId = buf.getShort(pos).toInt() and 0xFFFF
      val recLen = buf.getShort(pos + 2).toInt() and 0xFFFF
      if (pos + 4 + recLen > workbook.size) break
      val dataOff = pos + 4

      when (recId) {
        0x0085 -> { // BOUNDSHEET
          if (recLen >= 8) {
            val bofOffset = buf.getInt(dataOff)
            val nameLen = workbook[dataOff + 6].toInt() and 0xFF
            val flags = workbook[dataOff + 7].toInt() and 0xFF
            val isUtf16 = (flags and 0x01) != 0
            val nameStart = dataOff + 8
            val name =
              if (isUtf16 && nameStart + nameLen * 2 <= dataOff + recLen) {
                String(workbook, nameStart, nameLen * 2, Charsets.UTF_16LE)
              } else if (!isUtf16 && nameStart + nameLen <= dataOff + recLen) {
                String(workbook, nameStart, nameLen, Charsets.ISO_8859_1)
              } else {
                "Sheet ${sheetEntries.size + 1}"
              }
            sheetEntries.add(name to bofOffset)
          }
        }
        0x00FC -> { // SST
          parseBiff8Sst(workbook, pos, sharedStrings)
        }
      }
      pos += 4 + recLen
    }

    if (sheetEntries.isEmpty()) {
      return ParsedSpreadsheet(listOf(SpreadsheetSheet("Sheet 1", listOf(listOf("No sheets found")), 1)))
    }

    val sheets =
      sheetEntries.map { (name, startOffset) ->
        parseBiff8Sheet(name, workbook, startOffset, sharedStrings)
      }
    return ParsedSpreadsheet(sheets)
  }

  private fun parseBiff8Sst(workbook: ByteArray, sstOffset: Int, out: MutableList<String>) {
    val buf = ByteBuffer.wrap(workbook).order(ByteOrder.LITTLE_ENDIAN)
    if (sstOffset + 12 > workbook.size) return
    val sstLen = buf.getShort(sstOffset + 2).toInt() and 0xFFFF
    val uniqueCount = buf.getInt(sstOffset + 8)
    var curRecEnd = (sstOffset + 4 + sstLen).coerceAtMost(workbook.size)
    var p = sstOffset + 12

    fun ensureBytes(needed: Int): Boolean {
      if (p + needed <= curRecEnd) return true
      // Check if next record is CONTINUE (0x003C)
      if (curRecEnd + 4 <= workbook.size) {
        val nextId = buf.getShort(curRecEnd).toInt() and 0xFFFF
        val nextLen = buf.getShort(curRecEnd + 2).toInt() and 0xFFFF
        if (nextId == 0x003C) {
          p = curRecEnd + 4
          curRecEnd = (p + nextLen).coerceAtMost(workbook.size)
          return p + needed <= curRecEnd
        }
      }
      return false
    }

    for (i in 0 until uniqueCount.coerceIn(0, 50_000)) {
      if (!ensureBytes(3)) break
      val charCount = buf.getShort(p).toInt() and 0xFFFF
      val flags = workbook[p + 2].toInt() and 0xFF
      p += 3
      val hasAsian = (flags and 0x04) != 0
      val hasRich = (flags and 0x08) != 0
      var richRuns = 0
      var asianBytes = 0
      if (hasRich) {
        if (!ensureBytes(2)) break
        richRuns = buf.getShort(p).toInt() and 0xFFFF
        p += 2
      }
      if (hasAsian) {
        if (!ensureBytes(4)) break
        asianBytes = buf.getInt(p)
        p += 4
      }

      var isUtf16 = (flags and 0x01) != 0
      val sb = StringBuilder(charCount)
      var remaining = charCount
      while (remaining > 0) {
        if (p >= curRecEnd) {
          if (curRecEnd + 4 <= workbook.size &&
            (buf.getShort(curRecEnd).toInt() and 0xFFFF) == 0x003C
          ) {
            val nextLen = buf.getShort(curRecEnd + 2).toInt() and 0xFFFF
            p = curRecEnd + 4
            curRecEnd = (p + nextLen).coerceAtMost(workbook.size)
            if (p < curRecEnd) {
              isUtf16 = (workbook[p].toInt() and 0x01) != 0
              p += 1
            } else break
          } else break
        }
        val avail = curRecEnd - p
        val charsCanRead =
          if (isUtf16) (avail / 2).coerceAtMost(remaining) else avail.coerceAtMost(remaining)
        if (charsCanRead <= 0) break
        if (isUtf16) {
          sb.append(String(workbook, p, charsCanRead * 2, Charsets.UTF_16LE))
          p += charsCanRead * 2
        } else {
          sb.append(String(workbook, p, charsCanRead, Charsets.ISO_8859_1))
          p += charsCanRead
        }
        remaining -= charsCanRead
      }
      out.add(sb.toString())

      // Skip rich formatting + asian phonetic blocks across potential CONTINUE records
      var skip = richRuns * 4 + asianBytes
      while (skip > 0) {
        val avail = curRecEnd - p
        if (avail >= skip) {
          p += skip
          skip = 0
        } else {
          skip -= avail
          if (curRecEnd + 4 <= workbook.size &&
            (buf.getShort(curRecEnd).toInt() and 0xFFFF) == 0x003C
          ) {
            val nextLen = buf.getShort(curRecEnd + 2).toInt() and 0xFFFF
            p = curRecEnd + 4
            curRecEnd = (p + nextLen).coerceAtMost(workbook.size)
          } else break
        }
      }
    }
  }

  private fun parseBiff8Sheet(
    name: String,
    workbook: ByteArray,
    startOffset: Int,
    sharedStrings: List<String>,
  ): SpreadsheetSheet {
    val buf = ByteBuffer.wrap(workbook).order(ByteOrder.LITTLE_ENDIAN)
    val rowsMap = sortedMapOf<Int, MutableMap<Int, String>>()
    var maxCol = 0
    var pos = startOffset

    while (pos + 4 <= workbook.size) {
      val recId = buf.getShort(pos).toInt() and 0xFFFF
      val recLen = buf.getShort(pos + 2).toInt() and 0xFFFF
      if (pos + 4 + recLen > workbook.size) break
      val d = pos + 4

      when (recId) {
        0x000A -> break // EOF
        0x00FD -> { // LABELSST
          if (recLen >= 10) {
            val r = buf.getShort(d).toInt() and 0xFFFF
            val c = buf.getShort(d + 2).toInt() and 0xFFFF
            val sstIdx = buf.getInt(d + 6)
            if (sstIdx in sharedStrings.indices) {
              rowsMap.getOrPut(r) { HashMap() }[c] = sharedStrings[sstIdx]
              maxCol = max(maxCol, c + 1)
            }
          }
        }
        0x0203 -> { // NUMBER
          if (recLen >= 14) {
            val r = buf.getShort(d).toInt() and 0xFFFF
            val c = buf.getShort(d + 2).toInt() and 0xFFFF
            val num = buf.getDouble(d + 6)
            rowsMap.getOrPut(r) { HashMap() }[c] = formatDouble(num)
            maxCol = max(maxCol, c + 1)
          }
        }
        0x027E -> { // RK
          if (recLen >= 10) {
            val r = buf.getShort(d).toInt() and 0xFFFF
            val c = buf.getShort(d + 2).toInt() and 0xFFFF
            val num = decodeRk(buf.getInt(d + 6))
            rowsMap.getOrPut(r) { HashMap() }[c] = formatDouble(num)
            maxCol = max(maxCol, c + 1)
          }
        }
        0x00BD -> { // MULRK
          if (recLen >= 6) {
            val r = buf.getShort(d).toInt() and 0xFFFF
            val firstCol = buf.getShort(d + 2).toInt() and 0xFFFF
            val count = (recLen - 6) / 6
            val rowMap = rowsMap.getOrPut(r) { HashMap() }
            for (i in 0 until count) {
              val c = firstCol + i
              val rk = buf.getInt(d + 4 + i * 6 + 2)
              rowMap[c] = formatDouble(decodeRk(rk))
              maxCol = max(maxCol, c + 1)
            }
          }
        }
        0x0204 -> { // LABEL
          if (recLen >= 8) {
            val r = buf.getShort(d).toInt() and 0xFFFF
            val c = buf.getShort(d + 2).toInt() and 0xFFFF
            val len = buf.getShort(d + 6).toInt() and 0xFFFF
            if (d + 8 + len <= d + recLen) {
              val str = String(workbook, d + 8, len, Charsets.ISO_8859_1)
              rowsMap.getOrPut(r) { HashMap() }[c] = str
              maxCol = max(maxCol, c + 1)
            }
          }
        }
        0x0006 -> { // FORMULA cached numeric value
          if (recLen >= 14) {
            val r = buf.getShort(d).toInt() and 0xFFFF
            val c = buf.getShort(d + 2).toInt() and 0xFFFF
            val tagByte = workbook[d + 12].toInt() and 0xFF
            val tagEnd = workbook[d + 13].toInt() and 0xFF
            if (!(tagEnd == 0xFF && (tagByte == 0 || tagByte == 1 || tagByte == 2 || tagByte == 3))) {
              val num = buf.getDouble(d + 6)
              rowsMap.getOrPut(r) { HashMap() }[c] = formatDouble(num)
              maxCol = max(maxCol, c + 1)
            }
          }
        }
      }
      pos += 4 + recLen
    }

    if (rowsMap.isEmpty()) {
      return SpreadsheetSheet(name, listOf(listOf("")), 1)
    }
    val maxRow = (rowsMap.keys.maxOrNull() ?: 0).coerceAtMost(1999)
    val colCount = max(maxCol, 1).coerceAtMost(64)
    val list = ArrayList<List<String>>(maxRow + 1)
    for (r in 0..maxRow) {
      val map = rowsMap[r]
      list.add(List(colCount) { c -> map?.get(c) ?: "" })
    }
    return SpreadsheetSheet(name, list, colCount)
  }

  private fun decodeRk(rk: Int): Double {
    val isInt = (rk and 0x02) != 0
    val div100 = (rk and 0x01) != 0
    var value =
      if (isInt) {
        (rk shr 2).toDouble()
      } else {
        val bits = ((rk and -4).toLong()) shl 32
        java.lang.Double.longBitsToDouble(bits)
      }
    if (div100) value /= 100.0
    return value
  }

  private fun formatDouble(v: Double): String {
    if (v.isNaN() || v.isInfinite()) return ""
    return if (v % 1.0 == 0.0 && kotlin.math.abs(v) < 1e12) {
      v.toLong().toString()
    } else {
      DecimalFormat("#.####").format(v)
    }
  }

  private fun formatNumberString(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val num = trimmed.toDoubleOrNull() ?: return trimmed
    return if (trimmed.contains('.') && trimmed.length > 8) formatDouble(num) else trimmed
  }

  private fun parseCsvOrTextFallback(bytes: ByteArray): ParsedSpreadsheet {
    val text = bytes.toString(Charsets.UTF_8)
    val rows =
      text
        .lineSequence()
        .take(500)
        .map { line -> line.split('\t', ',', ';').map { it.trim() } }
        .toList()
        .ifEmpty { listOf(listOf("")) }
    val cols = (rows.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
    val normalized = rows.map { if (it.size >= cols) it else it + List(cols - it.size) { "" } }
    return ParsedSpreadsheet(listOf(SpreadsheetSheet("Sheet 1", normalized, cols)))
  }
}

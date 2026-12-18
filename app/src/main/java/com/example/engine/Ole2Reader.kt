package com.example.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Lightweight OLE2 Compound Binary File reader for legacy .doc, .xls, and .ppt files.
 */
object Ole2Reader {
  private val OLE2_MAGIC =
    byteArrayOf(
      0xD0.toByte(),
      0xCF.toByte(),
      0x11.toByte(),
      0xE0.toByte(),
      0xA1.toByte(),
      0xB1.toByte(),
      0x1A.toByte(),
      0xE1.toByte(),
    )

  private const val END_OF_CHAIN = -2 // 0xFFFFFFFE
  private const val FREE_SECT = -1 // 0xFFFFFFFF

  fun isOle2(bytes: ByteArray): Boolean {
    if (bytes.size < 512) return false
    for (i in OLE2_MAGIC.indices) {
      if (bytes[i] != OLE2_MAGIC[i]) return false
    }
    return true
  }

  fun readStreams(bytes: ByteArray): Map<String, ByteArray> {
    if (!isOle2(bytes)) return emptyMap()
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

    val sectorShift = buf.getShort(0x1E).toInt() and 0xFFFF
    val miniSectorShift = buf.getShort(0x20).toInt() and 0xFFFF
    val sectorSize = 1 shl sectorShift.coerceIn(9, 12)
    val miniSectorSize = 1 shl miniSectorShift.coerceIn(6, 9)

    val numFatSectors = buf.getInt(0x2C)
    val firstDirSector = buf.getInt(0x30)
    val miniStreamCutoff = buf.getInt(0x38)
    val firstMiniFatSector = buf.getInt(0x3C)
    val numMiniFatSectors = buf.getInt(0x40)
    val firstDifatSector = buf.getInt(0x44)
    val numDifatSectors = buf.getInt(0x48)

    fun sectorOffset(sector: Int): Int = 512 + sector * sectorSize

    fun readSector(sector: Int): ByteArray? {
      val off = sectorOffset(sector)
      if (sector < 0 || off < 0 || off + sectorSize > bytes.size) return null
      return bytes.copyOfRange(off, off + sectorSize)
    }

    // Collect FAT sector indices from header DIFAT (109 entries) + DIFAT chain
    val fatSectors = ArrayList<Int>(numFatSectors.coerceIn(0, 4096))
    for (i in 0 until 109) {
      val s = buf.getInt(0x4C + i * 4)
      if (s >= 0) fatSectors.add(s)
    }
    var difatSec = firstDifatSector
    var difatGuard = 0
    while (difatSec >= 0 && difatGuard++ < numDifatSectors + 4) {
      val secBytes = readSector(difatSec) ?: break
      val sb = ByteBuffer.wrap(secBytes).order(ByteOrder.LITTLE_ENDIAN)
      val entries = (sectorSize / 4) - 1
      for (i in 0 until entries) {
        val s = sb.getInt(i * 4)
        if (s >= 0) fatSectors.add(s)
      }
      difatSec = sb.getInt(entries * 4)
    }

    // Build FAT table
    val fat = IntArray(fatSectors.size * (sectorSize / 4))
    var fatPos = 0
    for (fs in fatSectors) {
      val sec = readSector(fs) ?: continue
      val sb = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN)
      for (i in 0 until sectorSize / 4) {
        if (fatPos < fat.size) fat[fatPos++] = sb.getInt(i * 4)
      }
    }

    fun readChain(startSector: Int, expectedSize: Int = Int.MAX_VALUE): ByteArray {
      if (startSector < 0) return ByteArray(0)
      val out = ByteArrayOutputStream()
      var cur = startSector
      val visited = HashSet<Int>()
      while (cur >= 0 && cur != END_OF_CHAIN && cur != FREE_SECT && visited.add(cur)) {
        val sec = readSector(cur) ?: break
        out.write(sec)
        if (out.size() >= expectedSize) break
        cur = if (cur < fat.size) fat[cur] else END_OF_CHAIN
      }
      val all = out.toByteArray()
      return if (expectedSize in 0 until all.size) all.copyOfRange(0, expectedSize) else all
    }

    // Read directory stream
    val dirBytes = readChain(firstDirSector)
    if (dirBytes.size < 128) return emptyMap()

    // Parse miniFAT & root mini-stream container
    val miniFatOut = ArrayList<Int>()
    var mfSec = firstMiniFatSector
    var mfGuard = 0
    val mfVisited = HashSet<Int>()
    while (mfSec >= 0 && mfSec != END_OF_CHAIN && mfGuard++ < numMiniFatSectors + 8 && mfVisited.add(mfSec)) {
      val sec = readSector(mfSec) ?: break
      val sb = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN)
      for (i in 0 until sectorSize / 4) miniFatOut.add(sb.getInt(i * 4))
      mfSec = if (mfSec < fat.size) fat[mfSec] else END_OF_CHAIN
    }

    var rootMiniStream = ByteArray(0)
    val entryCount = dirBytes.size / 128
    val db = ByteBuffer.wrap(dirBytes).order(ByteOrder.LITTLE_ENDIAN)

    // First pass: find root entry (type == 5) for mini-stream
    for (i in 0 until entryCount) {
      val base = i * 128
      val type = dirBytes[base + 66].toInt() and 0xFF
      if (type == 5) {
        val startSec = db.getInt(base + 116)
        val size = db.getInt(base + 120)
        rootMiniStream = readChain(startSec, size)
        break
      }
    }

    fun readMiniChain(startMiniSector: Int, expectedSize: Int): ByteArray {
      if (startMiniSector < 0 || rootMiniStream.isEmpty()) return ByteArray(0)
      val out = ByteArrayOutputStream()
      var cur = startMiniSector
      val visited = HashSet<Int>()
      while (cur >= 0 && cur != END_OF_CHAIN && cur != FREE_SECT && visited.add(cur)) {
        val off = cur * miniSectorSize
        if (off >= rootMiniStream.size) break
        val len = min(miniSectorSize, rootMiniStream.size - off)
        out.write(rootMiniStream, off, len)
        if (out.size() >= expectedSize) break
        cur = if (cur < miniFatOut.size) miniFatOut[cur] else END_OF_CHAIN
      }
      val all = out.toByteArray()
      return if (expectedSize in 0 until all.size) all.copyOfRange(0, expectedSize) else all
    }

    // Second pass: extract all stream entries (type == 2)
    val result = LinkedHashMap<String, ByteArray>()
    for (i in 0 until entryCount) {
      val base = i * 128
      val type = dirBytes[base + 66].toInt() and 0xFF
      if (type != 2) continue
      val nameLen = db.getShort(base + 64).toInt() and 0xFFFF
      if (nameLen < 2 || nameLen > 64) continue
      val nameBytes = dirBytes.copyOfRange(base, base + nameLen - 2)
      val name = String(nameBytes, Charsets.UTF_16LE)
      val startSec = db.getInt(base + 116)
      val size = db.getInt(base + 120)
      if (size <= 0 || size > 64 * 1024 * 1024) continue
      val data =
        if (size < miniStreamCutoff) readMiniChain(startSec, size) else readChain(startSec, size)
      result[name] = data
    }
    return result
  }
}

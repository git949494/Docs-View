package com.example.model

import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class DocumentCategory(val tabLabel: String) {
  ALL("All"),
  PDF("PDF"),
  DOC("DOC"),
  XLS("XLS"),
  PPT("PPT"),
  OFD("OFD"),
  TXT("TXT"),
}

enum class DocumentFormat(
  val extension: String,
  val category: DocumentCategory,
  val mimeType: String,
  val badgeLabel: String,
) {
  PDF("pdf", DocumentCategory.PDF, "application/pdf", "PDF"),
  DOC("doc", DocumentCategory.DOC, "application/msword", "DOC"),
  DOCX(
    "docx",
    DocumentCategory.DOC,
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "DOCX",
  ),
  ODT("odt", DocumentCategory.DOC, "application/vnd.oasis.opendocument.text", "ODT"),
  RTF("rtf", DocumentCategory.DOC, "application/rtf", "RTF"),
  XLS("xls", DocumentCategory.XLS, "application/vnd.ms-excel", "XLS"),
  XLSX(
    "xlsx",
    DocumentCategory.XLS,
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "XLSX",
  ),
  ODS("ods", DocumentCategory.XLS, "application/vnd.oasis.opendocument.spreadsheet", "ODS"),
  PPT("ppt", DocumentCategory.PPT, "application/vnd.ms-powerpoint", "PPT"),
  PPTX(
    "pptx",
    DocumentCategory.PPT,
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "PPTX",
  ),
  ODP("odp", DocumentCategory.PPT, "application/vnd.oasis.opendocument.presentation", "ODP"),
  OFD("ofd", DocumentCategory.OFD, "application/ofd", "OFD"),
  TXT("txt", DocumentCategory.TXT, "text/plain", "TXT");

  companion object {
    val supportedExtensions: Set<String> = entries.map { it.extension }.toSet()

    fun fromFileName(name: String): DocumentFormat? {
      val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
      return entries.firstOrNull { it.extension == ext }
    }

    fun fromExtension(ext: String): DocumentFormat? {
      val clean = ext.trimStart('.').lowercase(Locale.ROOT)
      return entries.firstOrNull { it.extension == clean }
    }
  }
}

sealed interface StorageEntry {
  val id: String
  val name: String
  val lastModified: Long
}

data class FolderItem(
  override val id: String,
  override val name: String,
  override val lastModified: Long,
  val pathOrUri: String,
  val treeUri: String? = null,
  val itemCount: Int = 0,
  val isSafTree: Boolean = false,
  val isWritable: Boolean = true,
) : StorageEntry

data class DocumentItem(
  override val id: String,
  override val name: String,
  override val lastModified: Long,
  val format: DocumentFormat,
  val sizeBytes: Long,
  val folderName: String,
  val parentPathOrUri: String,
  val filePath: String? = null,
  val contentUri: Uri,
  val isSafDocument: Boolean = false,
) : StorageEntry

object FormatUtils {
  fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${kb.toLong().coerceAtLeast(1)} KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) {
      return if (mb >= 10.0) "${mb.toLong()} MB" else String.format(Locale.US, "%.1f MB", mb)
    }
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.1f GB", gb)
  }

  fun formatRelativeOrDate(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (timestampMs <= 0L) return "Unknown"
    val diff = nowMs - timestampMs
    if (diff in 0L..120_000L) return "Just now"
    if (diff in 120_001L..3_600_000L) {
      val mins = (diff / 60_000L).coerceAtLeast(1L)
      return "$mins min ago"
    }
    val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
    val calTarget = Calendar.getInstance().apply { timeInMillis = timestampMs }
    val sameYear = calNow.get(Calendar.YEAR) == calTarget.get(Calendar.YEAR)
    val pattern = if (sameYear) "d MMMM" else "d MMM yyyy"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMs))
  }
}

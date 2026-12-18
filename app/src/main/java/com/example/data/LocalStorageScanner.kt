package com.example.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.model.DocumentFormat
import com.example.model.DocumentItem
import com.example.model.FolderItem
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ScanResult(
  val folders: List<FolderItem>,
  val documents: List<DocumentItem>,
  val hasAllFilesAccess: Boolean,
  val safFolderCount: Int,
)

class LocalStorageScanner(private val context: Context) {

  fun hasAllFilesAccess(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      Environment.isExternalStorageManager()
    } else {
      ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
        PackageManager.PERMISSION_GRANTED
    }
  }

  fun getAppDocsRoot(): File {
    val base = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
    val docsDir = File(base, "DocsView")
    if (!docsDir.exists()) {
      docsDir.mkdirs()
    }
    return docsDir
  }

  fun getDefaultWritableFolderRoot(): File {
    if (hasAllFilesAccess()) {
      val publicDocs =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
      if (publicDocs != null && (publicDocs.exists() || publicDocs.mkdirs()) && publicDocs.canWrite()) {
        return publicDocs
      }
    }
    return getAppDocsRoot()
  }

  suspend fun scanRoot(safTreeUris: Set<String>): ScanResult =
    withContext(Dispatchers.IO) {
      val foldersMap = LinkedHashMap<String, FolderItem>()
      val docsByKey = LinkedHashMap<String, DocumentItem>()
      val allFilesAccess = hasAllFilesAccess()

      // 1. Always scan app-managed DocsView folders (including empty user-created folders)
      val appRoot = getAppDocsRoot()
      scanDirectoryRecursive(
        rootDir = appRoot,
        currentDir = appRoot,
        isTopLevelParent = true,
        foldersOut = foldersMap,
        docsOut = docsByKey,
      )

      // 2. Scan all mounted storage volumes (internal + SD cards) if accessible
      val volumeRoots = getAccessibleVolumeRoots()
      for (volRoot in volumeRoots) {
        if (volRoot.exists() && volRoot.canRead()) {
          // Include top-level user folders in Documents/ if readable
          val publicDocs = File(volRoot, Environment.DIRECTORY_DOCUMENTS)
          if (publicDocs.exists() && publicDocs.canRead()) {
            publicDocs.listFiles()?.forEach { child ->
              if (child.isDirectory && !child.name.startsWith(".")) {
                val count = countSupportedDocsDirect(child)
                foldersMap.putIfAbsent(
                  child.absolutePath,
                  FolderItem(
                    id = "dir:${child.absolutePath}",
                    name = child.name,
                    lastModified = child.lastModified(),
                    pathOrUri = child.absolutePath,
                    itemCount = count,
                    isSafTree = false,
                    isWritable = child.canWrite(),
                  ),
                )
              }
            }
          }

          scanDirectoryRecursive(
            rootDir = volRoot,
            currentDir = volRoot,
            isTopLevelParent = false,
            foldersOut = foldersMap,
            docsOut = docsByKey,
          )
        }
      }

      // 3. Query MediaStore.Files for any documents visible via MediaStore
      scanMediaStore(docsByKey)

      // 4. Scan persisted SAF tree folders (including SD card trees granted via SAF)
      val activeSafTrees = getPersistedSafTrees(safTreeUris)
      for (treeUri in activeSafTrees) {
        scanSafTree(treeUri, foldersMap, docsByKey)
      }

      ScanResult(
        folders = foldersMap.values.toList(),
        documents = docsByKey.values.toList(),
        hasAllFilesAccess = allFilesAccess,
        safFolderCount = activeSafTrees.size,
      )
    }

  suspend fun scanFolderContents(folder: FolderItem): Pair<List<FolderItem>, List<DocumentItem>> =
    withContext(Dispatchers.IO) {
      if (folder.isSafTree) {
        val treeUri = Uri.parse(folder.treeUri ?: folder.pathOrUri)
        val docUri = Uri.parse(folder.pathOrUri)
        scanSafSingleFolder(treeUri, docUri, folder.name)
      } else {
        val dir = File(folder.pathOrUri)
        if (!dir.exists() || !dir.isDirectory) {
          return@withContext emptyList<FolderItem>() to emptyList()
        }
        val childFolders = mutableListOf<FolderItem>()
        val childDocs = mutableListOf<DocumentItem>()
        dir.listFiles()?.forEach { child ->
          if (child.name.startsWith(".")) return@forEach
          if (child.isDirectory) {
            childFolders.add(
              FolderItem(
                id = "dir:${child.absolutePath}",
                name = child.name,
                lastModified = child.lastModified(),
                pathOrUri = child.absolutePath,
                itemCount = countSupportedDocsDirect(child),
                isSafTree = false,
                isWritable = child.canWrite(),
              ),
            )
          } else if (child.isFile) {
            val format = DocumentFormat.fromFileName(child.name) ?: return@forEach
            childDocs.add(
              DocumentItem(
                id = "file:${child.absolutePath}",
                name = child.name,
                lastModified = child.lastModified(),
                format = format,
                sizeBytes = child.length(),
                folderName = dir.name,
                parentPathOrUri = dir.absolutePath,
                filePath = child.absolutePath,
                contentUri = uriForFile(child),
                isSafDocument = false,
              ),
            )
          }
        }
        childFolders to childDocs
      }
    }

  fun createFolder(name: String, parentFolder: FolderItem?): FolderItem? {
    val cleanName = name.trim().replace('/', '_').replace('\\', '_')
    if (cleanName.isEmpty()) return null

    if (parentFolder != null && parentFolder.isSafTree) {
      return runCatching {
        val treeUri = Uri.parse(parentFolder.treeUri ?: parentFolder.pathOrUri)
        val parentDocUri = Uri.parse(parentFolder.pathOrUri)
        val created =
          DocumentsContract.createDocument(
            context.contentResolver,
            parentDocUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            cleanName,
          ) ?: return null
        FolderItem(
          id = "saf:$created",
          name = cleanName,
          lastModified = System.currentTimeMillis(),
          pathOrUri = created.toString(),
          treeUri = treeUri.toString(),
          itemCount = 0,
          isSafTree = true,
          isWritable = true,
        )
      }.getOrNull()
    }

    val targetParent =
      if (parentFolder != null) File(parentFolder.pathOrUri) else getDefaultWritableFolderRoot()
    val candidate = File(targetParent, cleanName)
    val finalDir =
      if (candidate.exists()) candidate
      else if (candidate.mkdirs()) candidate
      else {
        // Fallback to app-managed storage if public directory isn't writable
        val fallback = File(getAppDocsRoot(), cleanName)
        if (fallback.exists() || fallback.mkdirs()) fallback else return null
      }

    return FolderItem(
      id = "dir:${finalDir.absolutePath}",
      name = finalDir.name,
      lastModified = finalDir.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis(),
      pathOrUri = finalDir.absolutePath,
      itemCount = countSupportedDocsDirect(finalDir),
      isSafTree = false,
      isWritable = finalDir.canWrite(),
    )
  }

  fun renameEntry(entryPathOrUri: String, isSaf: Boolean, newName: String): Boolean {
    val clean = newName.trim()
    if (clean.isEmpty()) return false
    return if (isSaf) {
      runCatching {
        DocumentsContract.renameDocument(context.contentResolver, Uri.parse(entryPathOrUri), clean) !=
          null
      }.getOrDefault(false)
    } else {
      val file = File(entryPathOrUri)
      if (!file.exists()) return false
      val target = File(file.parentFile, clean)
      file.renameTo(target)
    }
  }

  fun deleteEntry(entryPathOrUri: String, isSaf: Boolean): Boolean {
    return if (isSaf) {
      runCatching {
        DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(entryPathOrUri))
      }.getOrDefault(false)
    } else {
      val file = File(entryPathOrUri)
      if (!file.exists()) return false
      if (file.isDirectory) file.deleteRecursively() else file.delete()
    }
  }

  fun importDocumentUriToFolder(sourceUri: Uri, targetFolder: FolderItem?): DocumentItem? {
    val meta = resolveDocumentFromUri(sourceUri) ?: return null
    val destDir =
      if (targetFolder != null && !targetFolder.isSafTree) File(targetFolder.pathOrUri)
      else getDefaultWritableFolderRoot()

    if (targetFolder != null && targetFolder.isSafTree) {
      return runCatching {
        val treeUri = Uri.parse(targetFolder.treeUri ?: targetFolder.pathOrUri)
        val parentDocUri = Uri.parse(targetFolder.pathOrUri)
        val created =
          DocumentsContract.createDocument(
            context.contentResolver,
            parentDocUri,
            meta.format.mimeType,
            meta.name,
          ) ?: return null
        context.contentResolver.openInputStream(sourceUri)?.use { input ->
          context.contentResolver.openOutputStream(created)?.use { output ->
            input.copyTo(output)
          }
        }
        meta.copy(
          id = "saf:$created",
          contentUri = created,
          parentPathOrUri = targetFolder.pathOrUri,
          folderName = targetFolder.name,
          filePath = null,
          isSafDocument = true,
        )
      }.getOrNull()
    }

    return runCatching {
      if (!destDir.exists()) destDir.mkdirs()
      var destFile = File(destDir, meta.name)
      if (destFile.exists()) {
        val base = meta.name.substringBeforeLast('.')
        val ext = meta.name.substringAfterLast('.', "")
        var idx = 1
        while (destFile.exists()) {
          val candidate = if (ext.isNotEmpty()) "$base ($idx).$ext" else "$base ($idx)"
          destFile = File(destDir, candidate)
          idx++
        }
      }
      context.contentResolver.openInputStream(sourceUri)?.use { input ->
        destFile.outputStream().use { output -> input.copyTo(output) }
      } ?: return null

      meta.copy(
        id = "file:${destFile.absolutePath}",
        name = destFile.name,
        sizeBytes = destFile.length(),
        lastModified = destFile.lastModified(),
        folderName = destDir.name,
        parentPathOrUri = destDir.absolutePath,
        filePath = destFile.absolutePath,
        contentUri = uriForFile(destFile),
        isSafDocument = false,
      )
    }.getOrNull()
  }

  fun resolveDocumentFromUri(uri: Uri): DocumentItem? {
    if (uri.scheme == "file") {
      val path = uri.path ?: return null
      val file = File(path)
      val format = DocumentFormat.fromFileName(file.name) ?: return null
      return DocumentItem(
        id = "file:${file.absolutePath}",
        name = file.name,
        lastModified = file.lastModified(),
        format = format,
        sizeBytes = file.length(),
        folderName = file.parentFile?.name ?: "Device",
        parentPathOrUri = file.parentFile?.absolutePath ?: "",
        filePath = file.absolutePath,
        contentUri = uriForFile(file),
        isSafDocument = false,
      )
    }

    var displayName = "Document"
    var size = 0L
    var modified = System.currentTimeMillis()
    runCatching {
      context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
          val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
          val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
          if (nameIdx >= 0 && !cursor.isNull(nameIdx)) displayName = cursor.getString(nameIdx)
          if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
          if (modIdx >= 0 && !cursor.isNull(modIdx)) modified = cursor.getLong(modIdx)
        }
      }
    }

    val mime = context.contentResolver.getType(uri)
    val format =
      DocumentFormat.fromFileName(displayName)
        ?: DocumentFormat.entries.firstOrNull { it.mimeType == mime }
        ?: DocumentFormat.PDF

    return DocumentItem(
      id = "uri:$uri",
      name = displayName,
      lastModified = modified,
      format = format,
      sizeBytes = size,
      folderName = "External",
      parentPathOrUri = "",
      filePath = null,
      contentUri = uri,
      isSafDocument = true,
    )
  }

  private fun getAccessibleVolumeRoots(): List<File> {
    val roots = LinkedHashSet<File>()
    val primary = Environment.getExternalStorageDirectory()
    if (primary != null) roots.add(primary)

    // Detect secondary / SD card volumes via StorageManager
    runCatching {
      val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
      sm?.storageVolumes?.forEach { volume ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          volume.directory?.let { roots.add(it) }
        }
      }
    }

    // Fallback SD card discovery via external files dirs
    context.getExternalFilesDirs(null).filterNotNull().forEach { appDir ->
      val path = appDir.absolutePath
      val marker = "/Android/data/"
      val idx = path.indexOf(marker)
      if (idx > 0) {
        roots.add(File(path.substring(0, idx)))
      }
    }
    return roots.toList()
  }

  private fun scanDirectoryRecursive(
    rootDir: File,
    currentDir: File,
    isTopLevelParent: Boolean,
    foldersOut: MutableMap<String, FolderItem>,
    docsOut: MutableMap<String, DocumentItem>,
    depth: Int = 0,
  ) {
    if (depth > 8) return
    val name = currentDir.name
    if (
      depth > 0 &&
        (name.startsWith(".") ||
          name.equals("Android", ignoreCase = true) ||
          name.equals("cache", ignoreCase = true))
    ) {
      return
    }

    val children = currentDir.listFiles() ?: return
    for (child in children) {
      if (child.name.startsWith(".")) continue
      if (child.isDirectory) {
        if (isTopLevelParent && depth == 0) {
          val count = countSupportedDocsDirect(child)
          foldersOut.putIfAbsent(
            child.absolutePath,
            FolderItem(
              id = "dir:${child.absolutePath}",
              name = child.name,
              lastModified = child.lastModified(),
              pathOrUri = child.absolutePath,
              itemCount = count,
              isSafTree = false,
              isWritable = child.canWrite(),
            ),
          )
        }
        scanDirectoryRecursive(
          rootDir = rootDir,
          currentDir = child,
          isTopLevelParent = false,
          foldersOut = foldersOut,
          docsOut = docsOut,
          depth = depth + 1,
        )
      } else if (child.isFile) {
        val format = DocumentFormat.fromFileName(child.name) ?: continue
        val key = child.absolutePath.lowercase(Locale.ROOT)
        if (!docsOut.containsKey(key)) {
          val parentName =
            if (currentDir == rootDir) "Internal Storage" else currentDir.name
          docsOut[key] =
            DocumentItem(
              id = "file:${child.absolutePath}",
              name = child.name,
              lastModified = child.lastModified(),
              format = format,
              sizeBytes = child.length(),
              folderName = parentName,
              parentPathOrUri = currentDir.absolutePath,
              filePath = child.absolutePath,
              contentUri = uriForFile(child),
              isSafDocument = false,
            )
        }
      }
    }
  }

  private fun countSupportedDocsDirect(dir: File): Int {
    val files = dir.listFiles() ?: return 0
    return files.count { !it.name.startsWith(".") && (it.isDirectory || DocumentFormat.fromFileName(it.name) != null) }
  }

  @Suppress("DEPRECATION")
  private fun scanMediaStore(docsOut: MutableMap<String, DocumentItem>) {
    val collection =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
      } else {
        MediaStore.Files.getContentUri("external")
      }

    val projection =
      mutableListOf(
        MediaStore.Files.FileColumns._ID,
        MediaStore.Files.FileColumns.DISPLAY_NAME,
        MediaStore.Files.FileColumns.SIZE,
        MediaStore.Files.FileColumns.DATE_MODIFIED,
        MediaStore.Files.FileColumns.DATA,
      ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          add(MediaStore.Files.FileColumns.RELATIVE_PATH)
        }
      }.toTypedArray()

    runCatching {
      context.contentResolver
        .query(
          collection,
          projection,
          null,
          null,
          "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC",
        )
        ?.use { cursor ->
          val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
          val nameCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
          val sizeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
          val modCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
          val dataCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
          val relCol =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
              cursor.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH)
            } else -1

          while (cursor.moveToNext()) {
            val dataPath = if (dataCol >= 0) cursor.getString(dataCol) else null
            val name =
              (if (nameCol >= 0) cursor.getString(nameCol) else null)
                ?: dataPath?.substringAfterLast('/')
                ?: continue
            val format = DocumentFormat.fromFileName(name) ?: continue

            val dedupeKey = dataPath?.lowercase(Locale.ROOT) ?: "ms:${cursor.getLong(idCol)}"
            if (docsOut.containsKey(dedupeKey)) continue

            val id = cursor.getLong(idCol)
            val contentUri = ContentUris.withAppendedId(collection, id)
            val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
            val modSec = if (modCol >= 0) cursor.getLong(modCol) else 0L
            val relPath = if (relCol >= 0) cursor.getString(relCol) else null
            val folderName =
              relPath?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }
                ?: dataPath?.let { File(it).parentFile?.name }
                ?: "Device"

            docsOut[dedupeKey] =
              DocumentItem(
                id = "ms:$id",
                name = name,
                lastModified = modSec * 1000L,
                format = format,
                sizeBytes = size,
                folderName = folderName,
                parentPathOrUri = dataPath?.let { File(it).parent } ?: "",
                filePath = dataPath?.takeIf { File(it).canRead() },
                contentUri = contentUri,
                isSafDocument = dataPath == null,
              )
          }
        }
    }
  }

  private fun getPersistedSafTrees(savedUris: Set<String>): List<Uri> {
    val persisted =
      context.contentResolver.persistedUriPermissions
        .filter { it.isReadPermission }
        .map { it.uri }
        .toSet()
    val result = LinkedHashSet<Uri>(persisted)
    savedUris.forEach { str ->
      runCatching { Uri.parse(str) }.getOrNull()?.let { uri ->
        if (persisted.contains(uri)) result.add(uri)
      }
    }
    return result.toList()
  }

  private fun scanSafTree(
    treeUri: Uri,
    foldersOut: MutableMap<String, FolderItem>,
    docsOut: MutableMap<String, DocumentItem>,
  ) {
    runCatching {
      val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
      val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
      val rootName = querySafDisplayName(rootDocUri) ?: "Selected Folder"
      val childCount = countSafChildren(treeUri, rootDocId)

      foldersOut.putIfAbsent(
        rootDocUri.toString(),
        FolderItem(
          id = "saf:$rootDocUri",
          name = rootName,
          lastModified = System.currentTimeMillis(),
          pathOrUri = rootDocUri.toString(),
          treeUri = treeUri.toString(),
          itemCount = childCount,
          isSafTree = true,
          isWritable = true,
        ),
      )

      traverseSafRecursive(treeUri, rootDocId, rootName, docsOut, depth = 0)
    }
  }

  private fun traverseSafRecursive(
    treeUri: Uri,
    parentDocId: String,
    parentFolderName: String,
    docsOut: MutableMap<String, DocumentItem>,
    depth: Int,
  ) {
    if (depth > 6) return
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
    val projection =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
      )
    runCatching {
      context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
        val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
        val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
        val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

        while (cursor.moveToNext()) {
          val docId = cursor.getString(idIdx)
          val name = cursor.getString(nameIdx) ?: continue
          if (name.startsWith(".")) continue
          val mime = cursor.getString(mimeIdx) ?: ""
          if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
            traverseSafRecursive(treeUri, docId, name, docsOut, depth + 1)
          } else {
            val format = DocumentFormat.fromFileName(name) ?: continue
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val key = "saf:${docUri}"
            if (!docsOut.containsKey(key)) {
              docsOut[key] =
                DocumentItem(
                  id = key,
                  name = name,
                  lastModified = if (modIdx >= 0) cursor.getLong(modIdx) else 0L,
                  format = format,
                  sizeBytes = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L,
                  folderName = parentFolderName,
                  parentPathOrUri =
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId).toString(),
                  filePath = null,
                  contentUri = docUri,
                  isSafDocument = true,
                )
            }
          }
        }
      }
    }
  }

  private fun scanSafSingleFolder(
    treeUri: Uri,
    folderDocUri: Uri,
    folderName: String,
  ): Pair<List<FolderItem>, List<DocumentItem>> {
    val folders = mutableListOf<FolderItem>()
    val docs = mutableListOf<DocumentItem>()
    val parentDocId = DocumentsContract.getDocumentId(folderDocUri)
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
    val projection =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
      )
    runCatching {
      context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
        val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
        val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
        val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

        while (cursor.moveToNext()) {
          val docId = cursor.getString(idIdx)
          val name = cursor.getString(nameIdx) ?: continue
          if (name.startsWith(".")) continue
          val mime = cursor.getString(mimeIdx) ?: ""
          val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
          val modified = if (modIdx >= 0) cursor.getLong(modIdx) else 0L
          if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
            folders.add(
              FolderItem(
                id = "saf:$childUri",
                name = name,
                lastModified = modified,
                pathOrUri = childUri.toString(),
                treeUri = treeUri.toString(),
                itemCount = countSafChildren(treeUri, docId),
                isSafTree = true,
                isWritable = true,
              ),
            )
          } else {
            val format = DocumentFormat.fromFileName(name) ?: continue
            docs.add(
              DocumentItem(
                id = "saf:$childUri",
                name = name,
                lastModified = modified,
                format = format,
                sizeBytes = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L,
                folderName = folderName,
                parentPathOrUri = folderDocUri.toString(),
                filePath = null,
                contentUri = childUri,
                isSafDocument = true,
              ),
            )
          }
        }
      }
    }
    return folders to docs
  }

  private fun countSafChildren(treeUri: Uri, docId: String): Int {
    var count = 0
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
    runCatching {
      context.contentResolver
        .query(
          childrenUri,
          arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
          ),
          null,
          null,
          null,
        )
        ?.use { cursor ->
          while (cursor.moveToNext()) {
            val name = cursor.getString(0) ?: continue
            val mime = cursor.getString(1) ?: ""
            if (mime == DocumentsContract.Document.MIME_TYPE_DIR || DocumentFormat.fromFileName(name) != null) {
              count++
            }
          }
        }
    }
    return count
  }

  private fun querySafDisplayName(docUri: Uri): String? {
    return runCatching {
      context.contentResolver
        .query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()
  }

  fun uriForFile(file: File): Uri {
    return runCatching {
      FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrElse { Uri.fromFile(file) }
  }

  fun takePersistableTreePermission(treeUri: Uri) {
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    runCatching {
      context.contentResolver.takePersistableUriPermission(treeUri, flags)
    }.onFailure {
      runCatching {
        context.contentResolver.takePersistableUriPermission(
          treeUri,
          Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
      }
    }
  }
}

package com.example.viewmodel

import android.app.Application
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.LocalStorageScanner
import com.example.data.PreferencesRepository
import com.example.data.SortOption
import com.example.engine.DocumentContentParser
import com.example.engine.LoadedDocumentContent
import com.example.engine.PageCanvasRenderer
import com.example.engine.SpreadsheetParser
import com.example.engine.ThumbnailRepository
import com.example.engine.VisualPageSource
import com.example.model.DocumentCategory
import com.example.model.DocumentFormat
import com.example.model.DocumentItem
import com.example.model.FolderItem
import com.example.ui.theme.AppThemeMode
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ViewerUiState {
  data object Idle : ViewerUiState
  data class Loading(val document: DocumentItem) : ViewerUiState
  data class Ready(
    val document: DocumentItem,
    val content: LoadedDocumentContent,
  ) : ViewerUiState
  data class Error(val document: DocumentItem, val message: String) : ViewerUiState
}

data class HomeUiState(
  val isLoading: Boolean = true,
  val selectedCategory: DocumentCategory = DocumentCategory.ALL,
  val sortOption: SortOption = SortOption.DATE_DESC,
  val searchQuery: String = "",
  val isSearchActive: Boolean = false,
  val folderStack: List<FolderItem> = emptyList(),
  val folders: List<FolderItem> = emptyList(),
  val documents: List<DocumentItem> = emptyList(),
  val totalCount: Int = 0,
  val hasAllFilesAccess: Boolean = false,
  val safFolderCount: Int = 0,
  val safTreeUris: Set<String> = emptySet(),
  val statusMessage: String? = null,
)

class DocsViewModel(application: Application) : AndroidViewModel(application) {

  private val prefs = PreferencesRepository(application)
  private val scanner = LocalStorageScanner(application)
  val thumbnailRepository = ThumbnailRepository(application)

  val themeMode: StateFlow<AppThemeMode> =
    prefs.themeModeFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.Eagerly,
      initialValue = AppThemeMode.CLASSIC_BLACK,
    )

  private val selectedCategory = MutableStateFlow(DocumentCategory.ALL)
  private val searchQuery = MutableStateFlow("")
  private val isSearchActive = MutableStateFlow(false)
  private val folderStack = MutableStateFlow<List<FolderItem>>(emptyList())
  private val isScanning = MutableStateFlow(true)
  private val rawFolders = MutableStateFlow<List<FolderItem>>(emptyList())
  private val rawDocuments = MutableStateFlow<List<DocumentItem>>(emptyList())
  private val hasAllFilesAccess = MutableStateFlow(scanner.hasAllFilesAccess())
  private val safFolderCount = MutableStateFlow(0)
  private val statusMessage = MutableStateFlow<String?>(null)

  private val _viewerState = MutableStateFlow<ViewerUiState>(ViewerUiState.Idle)
  val viewerState: StateFlow<ViewerUiState> = _viewerState

  private val _showSettings = MutableStateFlow(false)
  val showSettings: StateFlow<Boolean> = _showSettings

  private var activePdfRenderer: PdfRenderer? = null
  private var activePdfPfd: ParcelFileDescriptor? = null

  private val mediaObserver =
    object : ContentObserver(Handler(Looper.getMainLooper())) {
      override fun onChange(selfChange: Boolean) {
        refreshStorage()
      }
    }

  val homeUiState: StateFlow<HomeUiState> =
    combine(
      isScanning,
      selectedCategory,
      prefs.sortOptionFlow,
      searchQuery,
      isSearchActive,
      folderStack,
      rawFolders,
      rawDocuments,
      hasAllFilesAccess,
      safFolderCount,
      prefs.safTreeUrisFlow,
      statusMessage,
    ) { values ->
      val loading = values[0] as Boolean
      val category = values[1] as DocumentCategory
      val sort = values[2] as SortOption
      val query = values[3] as String
      val searchOn = values[4] as Boolean
      @Suppress("UNCHECKED_CAST") val stack = values[5] as List<FolderItem>
      @Suppress("UNCHECKED_CAST") val folders = values[6] as List<FolderItem>
      @Suppress("UNCHECKED_CAST") val docs = values[7] as List<DocumentItem>
      val allFiles = values[8] as Boolean
      val safCount = values[9] as Int
      @Suppress("UNCHECKED_CAST") val safUris = values[10] as Set<String>
      val message = values[11] as String?

      val q = query.trim().lowercase()
      val visibleFolders =
        if (category == DocumentCategory.ALL) {
          folders
            .filter { q.isEmpty() || it.name.lowercase().contains(q) }
            .let { sortFolders(it, sort) }
        } else {
          emptyList()
        }

      val visibleDocs =
        docs
          .filter { doc ->
            (category == DocumentCategory.ALL || doc.format.category == category) &&
              (q.isEmpty() || doc.name.lowercase().contains(q))
          }
          .let { sortDocuments(it, sort) }

      HomeUiState(
        isLoading = loading,
        selectedCategory = category,
        sortOption = sort,
        searchQuery = query,
        isSearchActive = searchOn,
        folderStack = stack,
        folders = visibleFolders,
        documents = visibleDocs,
        totalCount = visibleFolders.size + visibleDocs.size,
        hasAllFilesAccess = allFiles,
        safFolderCount = safCount,
        safTreeUris = safUris,
        statusMessage = message,
      )
    }.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = HomeUiState(),
    )

  init {
    runCatching {
      application.contentResolver.registerContentObserver(
        MediaStore.Files.getContentUri("external"),
        true,
        mediaObserver,
      )
    }
    refreshStorage()
  }

  override fun onCleared() {
    super.onCleared()
    runCatching { getApplication<Application>().contentResolver.unregisterContentObserver(mediaObserver) }
    closeActivePdf()
  }

  fun refreshStorage() {
    viewModelScope.launch {
      isScanning.value = true
      hasAllFilesAccess.value = scanner.hasAllFilesAccess()
      val currentFolder = folderStack.value.lastOrNull()
      if (currentFolder == null) {
        val safUris = prefs.safTreeUrisFlow.first()
        val result = scanner.scanRoot(safUris)
        rawFolders.value = result.folders
        rawDocuments.value = result.documents
        hasAllFilesAccess.value = result.hasAllFilesAccess
        safFolderCount.value = result.safFolderCount
      } else {
        val (childFolders, childDocs) = scanner.scanFolderContents(currentFolder)
        rawFolders.value = childFolders
        rawDocuments.value = childDocs
      }
      isScanning.value = false
    }
  }

  fun setThemeMode(mode: AppThemeMode) {
    viewModelScope.launch { prefs.setThemeMode(mode) }
  }

  fun setCategory(category: DocumentCategory) {
    selectedCategory.value = category
  }

  fun setSortOption(option: SortOption) {
    viewModelScope.launch { prefs.setSortOption(option) }
  }

  fun setSearchQuery(query: String) {
    searchQuery.value = query
  }

  fun toggleSearch(active: Boolean) {
    isSearchActive.value = active
    if (!active) searchQuery.value = ""
  }

  fun openFolder(folder: FolderItem) {
    folderStack.value = folderStack.value + folder
    refreshStorage()
  }

  fun navigateBackFolder(): Boolean {
    val stack = folderStack.value
    if (stack.isEmpty()) return false
    folderStack.value = stack.dropLast(1)
    refreshStorage()
    return true
  }

  fun createNewFolder(name: String) {
    viewModelScope.launch(Dispatchers.IO) {
      val parent = folderStack.value.lastOrNull()
      val created = scanner.createFolder(name, parent)
      statusMessage.value =
        if (created != null) "Folder \"${created.name}\" created" else "Could not create folder"
      refreshStorage()
    }
  }

  fun renameDocument(doc: DocumentItem, newName: String) {
    viewModelScope.launch(Dispatchers.IO) {
      val target = doc.filePath ?: doc.contentUri.toString()
      val finalName =
        if (newName.contains('.')) newName.trim() else "${newName.trim()}.${doc.format.extension}"
      val ok = scanner.renameEntry(target, doc.filePath == null, finalName)
      statusMessage.value = if (ok) "Renamed to $finalName" else "Rename not permitted for this file"
      refreshStorage()
    }
  }

  fun deleteDocument(doc: DocumentItem) {
    viewModelScope.launch(Dispatchers.IO) {
      val target = doc.filePath ?: doc.contentUri.toString()
      val ok = scanner.deleteEntry(target, doc.filePath == null)
      statusMessage.value = if (ok) "Deleted ${doc.name}" else "Delete not permitted for this file"
      refreshStorage()
    }
  }

  fun renameFolder(folder: FolderItem, newName: String) {
    viewModelScope.launch(Dispatchers.IO) {
      val ok = scanner.renameEntry(folder.pathOrUri, folder.isSafTree, newName)
      statusMessage.value = if (ok) "Folder renamed" else "Could not rename folder"
      refreshStorage()
    }
  }

  fun deleteFolder(folder: FolderItem) {
    viewModelScope.launch(Dispatchers.IO) {
      val ok = scanner.deleteEntry(folder.pathOrUri, folder.isSafTree)
      statusMessage.value = if (ok) "Folder deleted" else "Could not delete folder"
      refreshStorage()
    }
  }

  fun addSafFolderTree(treeUri: Uri) {
    viewModelScope.launch {
      scanner.takePersistableTreePermission(treeUri)
      prefs.addSafTreeUri(treeUri.toString())
      statusMessage.value = "Folder added to library"
      refreshStorage()
    }
  }

  fun removeSafFolderTree(uriString: String) {
    viewModelScope.launch {
      prefs.removeSafTreeUri(uriString)
      statusMessage.value = "Folder removed"
      refreshStorage()
    }
  }

  fun openExternalDocumentUri(uri: Uri, importIntoCurrentFolder: Boolean = false) {
    viewModelScope.launch(Dispatchers.IO) {
      val doc =
        if (importIntoCurrentFolder) {
          scanner.importDocumentUriToFolder(uri, folderStack.value.lastOrNull())
            ?: scanner.resolveDocumentFromUri(uri)
        } else {
          scanner.resolveDocumentFromUri(uri)
        }
      if (doc != null) {
        if (importIntoCurrentFolder) refreshStorage()
        openDocument(doc)
      } else {
        statusMessage.value = "Unsupported document format"
      }
    }
  }

  fun clearStatusMessage() {
    statusMessage.value = null
  }

  fun openSettings(open: Boolean) {
    _showSettings.value = open
  }

  fun openDocument(doc: DocumentItem) {
    viewModelScope.launch {
      closeActivePdf()
      _viewerState.value = ViewerUiState.Loading(doc)

      val result =
        withContext(Dispatchers.IO) {
          runCatching { loadDocumentContent(doc) }
        }

      result.fold(
        onSuccess = { loaded -> _viewerState.value = ViewerUiState.Ready(doc, loaded) },
        onFailure = { err ->
          _viewerState.value =
            ViewerUiState.Error(doc, err.message ?: "Unable to open ${doc.name}")
        },
      )
    }
  }

  fun closeViewer() {
    closeActivePdf()
    _viewerState.value = ViewerUiState.Idle
  }

  suspend fun renderPdfPage(pageIndex: Int, targetWidth: Int): Bitmap? =
    withContext(Dispatchers.IO) {
      val renderer = activePdfRenderer ?: return@withContext null
      if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withContext null
      synchronized(renderer) {
        renderer.openPage(pageIndex).use { page ->
          val safeW = targetWidth.coerceIn(300, 2400)
          val ratio = page.height.toFloat() / page.width.coerceAtLeast(1)
          val h = (safeW * ratio).toInt().coerceAtLeast(1)
          val bmp = Bitmap.createBitmap(safeW, h, Bitmap.Config.ARGB_8888)
          Canvas(bmp).drawColor(Color.WHITE)
          page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
          bmp
        }
      }
    }

  private fun loadDocumentContent(doc: DocumentItem): LoadedDocumentContent {
    if (doc.format == DocumentFormat.PDF) {
      val pfd = openSeekablePdf(doc) ?: error("Unable to open PDF file")
      val renderer = PdfRenderer(pfd)
      activePdfPfd = pfd
      activePdfRenderer = renderer
      return LoadedDocumentContent.Pdf(pfd, renderer.pageCount)
    }

    val bytes = thumbnailRepository.readFullBytes(doc) ?: error("Unable to read file contents")
    return when (doc.format) {
      DocumentFormat.XLS,
      DocumentFormat.XLSX,
      DocumentFormat.ODS -> {
        val wb = SpreadsheetParser.parse(bytes, doc.format.extension)
        LoadedDocumentContent.Spreadsheet(wb)
      }
      DocumentFormat.PPT,
      DocumentFormat.PPTX,
      DocumentFormat.ODP -> {
        val slides = DocumentContentParser.parsePresentation(bytes, doc.format.extension)
        val total = slides.size.coerceAtLeast(1)
        LoadedDocumentContent.VisualPages(
          slides.map { VisualPageSource.SlidePage(it, total) },
        )
      }
      DocumentFormat.OFD -> {
        val pages = DocumentContentParser.parseOfd(bytes)
        if (pages.isEmpty()) error("No pages found in OFD document")
        LoadedDocumentContent.VisualPages(pages.map { VisualPageSource.OfdPageSource(it) })
      }
      DocumentFormat.DOC,
      DocumentFormat.DOCX,
      DocumentFormat.ODT,
      DocumentFormat.RTF,
      DocumentFormat.TXT -> {
        val blocks = DocumentContentParser.parseWordOrText(bytes, doc.format.extension)
        val pages =
          PageCanvasRenderer.paginateWordBlocks(
            blocks,
            monospace = doc.format == DocumentFormat.TXT,
          )
        LoadedDocumentContent.VisualPages(pages.map { VisualPageSource.WordPage(it) })
      }
      DocumentFormat.PDF -> error("Handled above")
    }
  }

  private fun openSeekablePdf(doc: DocumentItem): ParcelFileDescriptor? {
    doc.filePath?.let { path ->
      val f = File(path)
      if (f.exists() && f.canRead()) {
        return runCatching {
          ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull()
      }
    }
    return runCatching {
      getApplication<Application>().contentResolver.openFileDescriptor(doc.contentUri, "r")
    }.getOrNull()
      ?: thumbnailRepository.copyToTempFileForViewer(doc.contentUri, doc.name)?.let { temp ->
        runCatching { ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY) }
          .getOrNull()
      }
  }

  private fun closeActivePdf() {
    runCatching { activePdfRenderer?.close() }
    runCatching { activePdfPfd?.close() }
    activePdfRenderer = null
    activePdfPfd = null
  }

  private fun sortFolders(list: List<FolderItem>, sort: SortOption): List<FolderItem> =
    when (sort) {
      SortOption.DATE_DESC -> list.sortedByDescending { it.lastModified }
      SortOption.DATE_ASC -> list.sortedBy { it.lastModified }
      SortOption.NAME_ASC -> list.sortedBy { it.name.lowercase() }
      SortOption.NAME_DESC -> list.sortedByDescending { it.name.lowercase() }
      SortOption.SIZE_DESC -> list.sortedByDescending { it.itemCount }
      SortOption.SIZE_ASC -> list.sortedBy { it.itemCount }
    }

  private fun sortDocuments(list: List<DocumentItem>, sort: SortOption): List<DocumentItem> =
    when (sort) {
      SortOption.DATE_DESC -> list.sortedByDescending { it.lastModified }
      SortOption.DATE_ASC -> list.sortedBy { it.lastModified }
      SortOption.NAME_ASC -> list.sortedBy { it.name.lowercase() }
      SortOption.NAME_DESC -> list.sortedByDescending { it.name.lowercase() }
      SortOption.SIZE_DESC -> list.sortedByDescending { it.sizeBytes }
      SortOption.SIZE_ASC -> list.sortedBy { it.sizeBytes }
    }
}

package com.example

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.engine.DocumentActionsHelper
import com.example.ui.screens.DocumentViewerScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.DocsViewTheme
import com.example.viewmodel.DocsViewModel
import com.example.viewmodel.ViewerUiState

class MainActivity : ComponentActivity() {

  private val viewModel: DocsViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )

    handleIncomingIntent(intent)

    setContent {
      val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
      val homeState by viewModel.homeUiState.collectAsStateWithLifecycle()
      val viewerState by viewModel.viewerState.collectAsStateWithLifecycle()
      val showSettings by viewModel.showSettings.collectAsStateWithLifecycle()

      LaunchedEffect(themeMode) {
        val barStyle =
          if (themeMode == AppThemeMode.CLASSIC_BLACK) {
            SystemBarStyle.dark(Color.TRANSPARENT)
          } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
          }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
      }

      val legacyReadPermissionLauncher =
        rememberLauncherForActivityResult(
          contract = ActivityResultContracts.RequestPermission(),
        ) { _ ->
          viewModel.refreshStorage()
        }

      val allFilesSettingsLauncher =
        rememberLauncherForActivityResult(
          contract = ActivityResultContracts.StartActivityForResult(),
        ) {
          viewModel.refreshStorage()
        }

      val safTreeLauncher =
        rememberLauncherForActivityResult(
          contract = ActivityResultContracts.OpenDocumentTree(),
        ) { uri ->
          if (uri != null) {
            viewModel.addSafFolderTree(uri)
          }
        }

      val safOpenDocLauncher =
        rememberLauncherForActivityResult(
          contract = ActivityResultContracts.OpenDocument(),
        ) { uri ->
          if (uri != null) {
            viewModel.openExternalDocumentUri(uri, importIntoCurrentFolder = true)
          }
        }

      val requestStoragePermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          val intent =
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
              data = Uri.parse("package:$packageName")
            }
          runCatching { allFilesSettingsLauncher.launch(intent) }.onFailure {
            allFilesSettingsLauncher.launch(
              Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
          }
        } else {
          legacyReadPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
      }

      val launchSafDocPicker: () -> Unit = {
        safOpenDocLauncher.launch(
          arrayOf(
            "application/pdf",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.oasis.opendocument.text",
            "application/vnd.oasis.opendocument.spreadsheet",
            "application/vnd.oasis.opendocument.presentation",
            "application/rtf",
            "text/rtf",
            "text/plain",
            "*/*",
          ),
        )
      }

      DocsViewTheme(themeMode = themeMode) {
        when {
          viewerState !is ViewerUiState.Idle -> {
            DocumentViewerScreen(
              viewerState = viewerState,
              onBack = { viewModel.closeViewer() },
              onShare = { doc -> DocumentActionsHelper.shareDocument(this, doc) },
              onPrint = { doc, loaded ->
                DocumentActionsHelper.printDocument(
                  context = this,
                  doc = doc,
                  loadedContent = loaded,
                  thumbnailRepository = viewModel.thumbnailRepository,
                )
              },
              onRenderPdfPage = { pageIdx, widthPx ->
                viewModel.renderPdfPage(pageIdx, widthPx)
              },
            )
          }
          showSettings -> {
            SettingsScreen(
              currentTheme = themeMode,
              hasAllFilesAccess = homeState.hasAllFilesAccess,
              safTreeUris = homeState.safTreeUris,
              onSelectTheme = { viewModel.setThemeMode(it) },
              onRefreshAllDocuments = {
                viewModel.refreshStorage()
                viewModel.openSettings(false)
              },
              onManageStoragePermissions = requestStoragePermission,
              onAddSafFolder = { safTreeLauncher.launch(null) },
              onRemoveSafFolder = { viewModel.removeSafFolderTree(it) },
              onBack = { viewModel.openSettings(false) },
            )
          }
          else -> {
            if (homeState.folderStack.isNotEmpty() || homeState.isSearchActive) {
              BackHandler {
                if (homeState.isSearchActive) {
                  viewModel.toggleSearch(false)
                } else {
                  viewModel.navigateBackFolder()
                }
              }
            }

            HomeScreen(
              uiState = homeState,
              thumbnailRepository = viewModel.thumbnailRepository,
              onSelectCategory = { viewModel.setCategory(it) },
              onSelectSort = { viewModel.setSortOption(it) },
              onSearchQueryChange = { viewModel.setSearchQuery(it) },
              onToggleSearch = { viewModel.toggleSearch(it) },
              onOpenFolder = { viewModel.openFolder(it) },
              onNavigateBackFolder = { viewModel.navigateBackFolder() },
              onOpenDocument = { viewModel.openDocument(it) },
              onCreateFolder = { viewModel.createNewFolder(it) },
              onRenameDocument = { doc, newName -> viewModel.renameDocument(doc, newName) },
              onDeleteDocument = { doc -> viewModel.deleteDocument(doc) },
              onRenameFolder = { folder, newName -> viewModel.renameFolder(folder, newName) },
              onDeleteFolder = { folder -> viewModel.deleteFolder(folder) },
              onShareDocument = { doc -> DocumentActionsHelper.shareDocument(this, doc) },
              onPrintDocument = { doc ->
                DocumentActionsHelper.printDocument(
                  context = this,
                  doc = doc,
                  loadedContent = null,
                  thumbnailRepository = viewModel.thumbnailRepository,
                )
              },
              onRefresh = { viewModel.refreshStorage() },
              onRequestStorageAccess = requestStoragePermission,
              onPickSafFolder = { safTreeLauncher.launch(null) },
              onPickSafDocument = launchSafDocPicker,
              onOpenSettings = { viewModel.openSettings(true) },
              onClearStatusMessage = { viewModel.clearStatusMessage() },
            )
          }
        }
      }
    }
  }

  override fun onResume() {
    super.onResume()
    viewModel.refreshStorage()
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleIncomingIntent(intent)
  }

  private fun handleIncomingIntent(intent: Intent?) {
    if (intent?.action == Intent.ACTION_VIEW) {
      val uri = intent.data ?: return
      viewModel.openExternalDocumentUri(uri, importIntoCurrentFolder = false)
    }
  }
}

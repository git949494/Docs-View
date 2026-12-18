package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.SortOption
import com.example.engine.ThumbnailRepository
import com.example.model.DocumentCategory
import com.example.model.DocumentFormat
import com.example.model.DocumentItem
import com.example.model.FolderItem
import com.example.model.FormatUtils
import com.example.ui.theme.BadgeDocBlue
import com.example.ui.theme.BadgeOfdPurple
import com.example.ui.theme.BadgePdfRed
import com.example.ui.theme.BadgePptOrange
import com.example.ui.theme.BadgeTxtSlate
import com.example.ui.theme.BadgeXlsGreen
import com.example.ui.theme.LocalDocsColors
import com.example.viewmodel.HomeUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
  uiState: HomeUiState,
  thumbnailRepository: ThumbnailRepository,
  onSelectCategory: (DocumentCategory) -> Unit,
  onSelectSort: (SortOption) -> Unit,
  onSearchQueryChange: (String) -> Unit,
  onToggleSearch: (Boolean) -> Unit,
  onOpenFolder: (FolderItem) -> Unit,
  onNavigateBackFolder: () -> Unit,
  onOpenDocument: (DocumentItem) -> Unit,
  onCreateFolder: (String) -> Unit,
  onRenameDocument: (DocumentItem, String) -> Unit,
  onDeleteDocument: (DocumentItem) -> Unit,
  onRenameFolder: (FolderItem, String) -> Unit,
  onDeleteFolder: (FolderItem) -> Unit,
  onShareDocument: (DocumentItem) -> Unit,
  onPrintDocument: (DocumentItem) -> Unit,
  onRefresh: () -> Unit,
  onRequestStorageAccess: () -> Unit,
  onPickSafFolder: () -> Unit,
  onPickSafDocument: () -> Unit,
  onOpenSettings: () -> Unit,
  onClearStatusMessage: () -> Unit,
) {
  val docsColors = LocalDocsColors.current
  val snackbarHostState = remember { SnackbarHostState() }

  var showMoreMenu by remember { mutableStateOf(false) }
  var showSortMenu by remember { mutableStateOf(false) }
  var showCreateFolderDialog by remember { mutableStateOf(false) }
  var permissionBannerDismissed by remember { mutableStateOf(false) }

  var selectedDocForAction by remember { mutableStateOf<DocumentItem?>(null) }
  var docToRename by remember { mutableStateOf<DocumentItem?>(null) }
  var docToDelete by remember { mutableStateOf<DocumentItem?>(null) }
  var docForDetails by remember { mutableStateOf<DocumentItem?>(null) }

  var selectedFolderForAction by remember { mutableStateOf<FolderItem?>(null) }
  var folderToRename by remember { mutableStateOf<FolderItem?>(null) }
  var folderToDelete by remember { mutableStateOf<FolderItem?>(null) }

  LaunchedEffect(uiState.statusMessage) {
    val msg = uiState.statusMessage
    if (msg != null) {
      snackbarHostState.showSnackbar(msg)
      onClearStatusMessage()
    }
  }

  Scaffold(
    containerColor = docsColors.background,
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    topBar = {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .background(docsColors.background)
            .windowInsetsPadding(WindowInsets.statusBars),
      ) {
        HomeTopBar(
          title = uiState.folderStack.lastOrNull()?.name ?: stringResource(R.string.app_name),
          canNavigateUp = uiState.folderStack.isNotEmpty(),
          isSearchActive = uiState.isSearchActive,
          searchQuery = uiState.searchQuery,
          onNavigateUp = onNavigateBackFolder,
          onSearchQueryChange = onSearchQueryChange,
          onToggleSearch = onToggleSearch,
          onCreateFolderClick = { showCreateFolderDialog = true },
          showMoreMenu = showMoreMenu,
          onMoreMenuToggle = { showMoreMenu = it },
          onRefresh = {
            showMoreMenu = false
            onRefresh()
          },
          onOpenSafDoc = {
            showMoreMenu = false
            onPickSafDocument()
          },
          onAddSafFolder = {
            showMoreMenu = false
            onPickSafFolder()
          },
          onOpenSettings = {
            showMoreMenu = false
            onOpenSettings()
          },
        )

        CategoryTabStrip(
          selected = uiState.selectedCategory,
          onSelect = onSelectCategory,
        )
        HorizontalDivider(thickness = 0.5.dp, color = docsColors.separator)
      }
    },
  ) { innerPadding ->
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .background(docsColors.background)
          .padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      Column(
        modifier =
          Modifier
            .fillMaxSize()
            .widthIn(max = 720.dp),
      ) {
        // Document information & sorting row
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "${uiState.totalCount} in total",
            style = MaterialTheme.typography.titleSmall,
            color = docsColors.primaryText,
            modifier = Modifier.testTag("total_count_text"),
          )

          Box {
            Row(
              modifier =
                Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .clickable { showSortMenu = true }
                  .padding(horizontal = 10.dp, vertical = 12.dp)
                  .testTag("sort_button"),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = uiState.sortOption.label,
                style = MaterialTheme.typography.bodyMedium,
                color = docsColors.primaryText,
              )
              Spacer(modifier = Modifier.width(4.dp))
              Icon(
                imageVector = Icons.Rounded.UnfoldMore,
                contentDescription = stringResource(R.string.sort_by),
                tint = docsColors.secondaryText,
                modifier = Modifier.size(18.dp),
              )
            }

            DropdownMenu(
              expanded = showSortMenu,
              onDismissRequest = { showSortMenu = false },
              containerColor = docsColors.surfaceElevated,
            ) {
              SortOption.entries.forEach { option ->
                DropdownMenuItem(
                  text = {
                    Text(
                      text = option.label,
                      color =
                        if (option == uiState.sortOption) docsColors.accent
                        else docsColors.primaryText,
                      fontWeight =
                        if (option == uiState.sortOption) FontWeight.SemiBold else FontWeight.Normal,
                    )
                  },
                  trailingIcon = {
                    if (option == uiState.sortOption) {
                      Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = docsColors.accent,
                        modifier = Modifier.size(18.dp),
                      )
                    }
                  },
                  onClick = {
                    showSortMenu = false
                    onSelectSort(option)
                  },
                )
              }
            }
          }
        }

        // Optional Storage Access prompt banner if All Files Access is not granted
        AnimatedVisibility(
          visible =
            !uiState.hasAllFilesAccess &&
              !permissionBannerDismissed &&
              uiState.folderStack.isEmpty(),
          enter = fadeIn() + expandVertically(),
          exit = fadeOut() + shrinkVertically(),
        ) {
          StorageAccessBanner(
            onGrantAllFiles = onRequestStorageAccess,
            onAddSafFolder = onPickSafFolder,
            onDismiss = { permissionBannerDismissed = true },
          )
        }

        PullToRefreshBox(
          isRefreshing = uiState.isLoading,
          onRefresh = onRefresh,
          modifier = Modifier.fillMaxSize(),
        ) {
          if (!uiState.isLoading && uiState.folders.isEmpty() && uiState.documents.isEmpty()) {
            EmptyDocumentsState(
              isSearching = uiState.searchQuery.isNotBlank(),
              hasAllFilesAccess = uiState.hasAllFilesAccess,
              onRequestStorageAccess = onRequestStorageAccess,
              onPickSafFolder = onPickSafFolder,
              onPickSafDocument = onPickSafDocument,
              onRefresh = onRefresh,
            )
          } else {
            LazyColumn(
              modifier = Modifier.fillMaxSize().testTag("documents_list"),
              contentPadding = PaddingValues(bottom = 28.dp),
            ) {
              items(
                items = uiState.folders,
                key = { it.id },
              ) { folder ->
                FolderRowItem(
                  folder = folder,
                  onClick = { onOpenFolder(folder) },
                  onLongClick = { selectedFolderForAction = folder },
                )
                HorizontalDivider(
                  thickness = 0.5.dp,
                  color = docsColors.separator,
                  modifier = Modifier.padding(start = 76.dp),
                )
              }

              items(
                items = uiState.documents,
                key = { it.id },
              ) { doc ->
                DocumentRowItem(
                  doc = doc,
                  showFolderInfo = uiState.folderStack.isEmpty(),
                  thumbnailRepository = thumbnailRepository,
                  onClick = { onOpenDocument(doc) },
                  onLongClick = { selectedDocForAction = doc },
                )
                HorizontalDivider(
                  thickness = 0.5.dp,
                  color = docsColors.separator,
                  modifier = Modifier.padding(start = 76.dp),
                )
              }
            }
          }
        }
      }
    }
  }

  // Create New Folder dialog
  if (showCreateFolderDialog) {
    TextInputDialog(
      title = "Create New Folder",
      initialValue = "",
      placeholder = "Folder name",
      confirmLabel = "Create",
      onDismiss = { showCreateFolderDialog = false },
      onConfirm = { name ->
        showCreateFolderDialog = false
        onCreateFolder(name)
      },
    )
  }

  // Document long-press action dialog
  selectedDocForAction?.let { doc ->
    DocumentActionsDialog(
      doc = doc,
      onDismiss = { selectedDocForAction = null },
      onOpen = {
        selectedDocForAction = null
        onOpenDocument(doc)
      },
      onShare = {
        selectedDocForAction = null
        onShareDocument(doc)
      },
      onPrint = {
        selectedDocForAction = null
        onPrintDocument(doc)
      },
      onRename = {
        selectedDocForAction = null
        docToRename = doc
      },
      onDelete = {
        selectedDocForAction = null
        docToDelete = doc
      },
      onDetails = {
        selectedDocForAction = null
        docForDetails = doc
      },
    )
  }

  // Folder long-press action dialog
  selectedFolderForAction?.let { folder ->
    AlertDialog(
      onDismissRequest = { selectedFolderForAction = null },
      containerColor = docsColors.surfaceElevated,
      titleContentColor = docsColors.primaryText,
      textContentColor = docsColors.secondaryText,
      title = { Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
      text = {
        Column {
          DialogActionRow(Icons.Outlined.FolderOpen, "Open folder") {
            selectedFolderForAction = null
            onOpenFolder(folder)
          }
          DialogActionRow(Icons.Outlined.DriveFileRenameOutline, "Rename") {
            selectedFolderForAction = null
            folderToRename = folder
          }
          DialogActionRow(Icons.Outlined.Delete, "Delete folder") {
            selectedFolderForAction = null
            folderToDelete = folder
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { selectedFolderForAction = null }) {
          Text("Close", color = docsColors.accent)
        }
      },
    )
  }

  docToRename?.let { doc ->
    TextInputDialog(
      title = "Rename Document",
      initialValue = doc.name,
      placeholder = "File name",
      confirmLabel = "Rename",
      onDismiss = { docToRename = null },
      onConfirm = { newName ->
        docToRename = null
        onRenameDocument(doc, newName)
      },
    )
  }

  docToDelete?.let { doc ->
    ConfirmDeleteDialog(
      title = "Delete Document",
      message = "Delete \"${doc.name}\" from device storage?",
      onDismiss = { docToDelete = null },
      onConfirm = {
        docToDelete = null
        onDeleteDocument(doc)
      },
    )
  }

  folderToRename?.let { folder ->
    TextInputDialog(
      title = "Rename Folder",
      initialValue = folder.name,
      placeholder = "Folder name",
      confirmLabel = "Rename",
      onDismiss = { folderToRename = null },
      onConfirm = { newName ->
        folderToRename = null
        onRenameFolder(folder, newName)
      },
    )
  }

  folderToDelete?.let { folder ->
    ConfirmDeleteDialog(
      title = "Delete Folder",
      message = "Delete folder \"${folder.name}\" and its contents?",
      onDismiss = { folderToDelete = null },
      onConfirm = {
        folderToDelete = null
        onDeleteFolder(folder)
      },
    )
  }

  docForDetails?.let { doc ->
    DocumentDetailsDialog(doc = doc, onDismiss = { docForDetails = null })
  }
}

@Composable
private fun HomeTopBar(
  title: String,
  canNavigateUp: Boolean,
  isSearchActive: Boolean,
  searchQuery: String,
  onNavigateUp: () -> Unit,
  onSearchQueryChange: (String) -> Unit,
  onToggleSearch: (Boolean) -> Unit,
  onCreateFolderClick: () -> Unit,
  showMoreMenu: Boolean,
  onMoreMenuToggle: (Boolean) -> Unit,
  onRefresh: () -> Unit,
  onOpenSafDoc: () -> Unit,
  onAddSafFolder: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  val docsColors = LocalDocsColors.current

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .height(58.dp)
        .padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (isSearchActive) {
      IconButton(
        onClick = { onToggleSearch(false) },
        modifier = Modifier.testTag("close_search_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = stringResource(R.string.action_back),
          tint = docsColors.primaryText,
        )
      }

      BasicTextField(
        value = searchQuery,
        onValueChange = onSearchQueryChange,
        singleLine = true,
        cursorBrush = SolidColor(docsColors.accent),
        textStyle =
          TextStyle(
            color = docsColors.primaryText,
            fontSize = 16.sp,
            fontFamily = MaterialTheme.typography.bodyLarge.fontFamily,
          ),
        modifier =
          Modifier
            .weight(1f)
            .padding(horizontal = 8.dp)
            .testTag("search_input"),
        decorationBox = { inner ->
          Box(contentAlignment = Alignment.CenterStart) {
            if (searchQuery.isEmpty()) {
              Text(
                text = stringResource(R.string.search_hint),
                color = docsColors.secondaryText,
                fontSize = 16.sp,
              )
            }
            inner()
          }
        },
      )

      if (searchQuery.isNotEmpty()) {
        IconButton(
          onClick = { onSearchQueryChange("") },
          modifier = Modifier.testTag("clear_search_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = stringResource(R.string.clear_search),
            tint = docsColors.secondaryText,
          )
        }
      }
    } else {
      if (canNavigateUp) {
        IconButton(
          onClick = onNavigateUp,
          modifier = Modifier.testTag("folder_back_button"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = stringResource(R.string.action_back),
            tint = docsColors.primaryText,
          )
        }
      } else {
        Spacer(modifier = Modifier.width(12.dp))
      }

      Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        color = docsColors.primaryText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )

      IconButton(
        onClick = onCreateFolderClick,
        modifier = Modifier.testTag("create_folder_button"),
      ) {
        Icon(
          imageVector = Icons.Outlined.CreateNewFolder,
          contentDescription = stringResource(R.string.action_create_folder),
          tint = docsColors.primaryText,
        )
      }

      IconButton(
        onClick = { onToggleSearch(true) },
        modifier = Modifier.testTag("search_button"),
      ) {
        Icon(
          imageVector = Icons.Rounded.Search,
          contentDescription = stringResource(R.string.action_search),
          tint = docsColors.primaryText,
        )
      }

      Box {
        IconButton(
          onClick = { onMoreMenuToggle(true) },
          modifier = Modifier.testTag("more_menu_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.MoreVert,
            contentDescription = stringResource(R.string.action_more),
            tint = docsColors.primaryText,
          )
        }

        DropdownMenu(
          expanded = showMoreMenu,
          onDismissRequest = { onMoreMenuToggle(false) },
          containerColor = docsColors.surfaceElevated,
        ) {
          DropdownMenuItem(
            text = { Text("Refresh Storage", color = docsColors.primaryText) },
            leadingIcon = {
              Icon(Icons.Rounded.Refresh, contentDescription = null, tint = docsColors.primaryText)
            },
            onClick = onRefresh,
          )
          DropdownMenuItem(
            text = { Text("Open Document", color = docsColors.primaryText) },
            leadingIcon = {
              Icon(
                Icons.Rounded.Description,
                contentDescription = null,
                tint = docsColors.primaryText,
              )
            },
            onClick = onOpenSafDoc,
          )
          DropdownMenuItem(
            text = { Text("Add Folder (SAF)", color = docsColors.primaryText) },
            leadingIcon = {
              Icon(
                Icons.Outlined.FolderOpen,
                contentDescription = null,
                tint = docsColors.primaryText,
              )
            },
            onClick = onAddSafFolder,
          )
          HorizontalDivider(color = docsColors.separator)
          DropdownMenuItem(
            text = { Text("Settings", color = docsColors.primaryText) },
            leadingIcon = {
              Icon(
                Icons.Rounded.Settings,
                contentDescription = null,
                tint = docsColors.primaryText,
              )
            },
            onClick = onOpenSettings,
            modifier = Modifier.testTag("menu_settings_item"),
          )
        }
      }
    }
  }
}

@Composable
private fun CategoryTabStrip(
  selected: DocumentCategory,
  onSelect: (DocumentCategory) -> Unit,
) {
  val docsColors = LocalDocsColors.current

  LazyRow(
    modifier = Modifier.fillMaxWidth().testTag("category_tabs"),
    contentPadding = PaddingValues(horizontal = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    items(DocumentCategory.entries) { cat ->
      val isSelected = cat == selected
      Column(
        modifier =
          Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable { onSelect(cat) }
            .padding(horizontal = 12.dp)
            .height(48.dp)
            .testTag("tab_${cat.name.lowercase()}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
      ) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = cat.tabLabel,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
          color = if (isSelected) docsColors.primaryText else docsColors.secondaryText,
        )
        Box(
          modifier =
            Modifier
              .width(28.dp)
              .height(2.5.dp)
              .background(
                color = if (isSelected) docsColors.tabIndicator else Color.Transparent,
                shape = RoundedCornerShape(2.dp),
              ),
        )
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderRowItem(
  folder: FolderItem,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
) {
  val docsColors = LocalDocsColors.current

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier.size(48.dp),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.Folder,
        contentDescription = null,
        tint = docsColors.folderIcon,
        modifier = Modifier.size(44.dp),
      )
    }

    Spacer(modifier = Modifier.width(14.dp))

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = folder.name,
        style = MaterialTheme.typography.titleMedium,
        color = docsColors.primaryText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(modifier = Modifier.height(3.dp))
      Text(
        text =
          "${folder.itemCount} items  |  ${FormatUtils.formatRelativeOrDate(folder.lastModified)}",
        style = MaterialTheme.typography.bodySmall,
        color = docsColors.secondaryText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Icon(
      imageVector = Icons.Rounded.ChevronRight,
      contentDescription = null,
      tint = docsColors.secondaryText,
      modifier = Modifier.size(22.dp),
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentRowItem(
  doc: DocumentItem,
  showFolderInfo: Boolean,
  thumbnailRepository: ThumbnailRepository,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
) {
  val docsColors = LocalDocsColors.current
  val thumbnail by
    produceState<Bitmap?>(initialValue = null, key1 = doc.id, key2 = doc.lastModified) {
      value = thumbnailRepository.getThumbnail(doc)
    }

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .padding(horizontal = 16.dp, vertical = 13.dp)
        .testTag("doc_item_${doc.id}"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    // Rounded Document Thumbnail
    Box(
      modifier =
        Modifier
          .width(46.dp)
          .height(54.dp)
          .clip(RoundedCornerShape(6.dp))
          .background(Color.White)
          .border(0.8.dp, docsColors.border, RoundedCornerShape(6.dp)),
      contentAlignment = Alignment.Center,
    ) {
      val bmp = thumbnail
      if (bmp != null) {
        Image(
          bitmap = bmp.asImageBitmap(),
          contentDescription = doc.name,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
      } else {
        DocumentFormatFallbackThumb(doc.format)
      }
    }

    Spacer(modifier = Modifier.width(14.dp))

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = doc.name,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Normal,
        color = docsColors.primaryText,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(modifier = Modifier.height(4.dp))
      val metaParts = buildString {
        append(FormatUtils.formatFileSize(doc.sizeBytes))
        append("  |  ")
        append(FormatUtils.formatRelativeOrDate(doc.lastModified))
        if (showFolderInfo && doc.folderName.isNotEmpty()) {
          append("  |  ")
          append(doc.folderName)
        }
      }
      Text(
        text = metaParts,
        style = MaterialTheme.typography.bodySmall,
        color = docsColors.secondaryText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun DocumentFormatFallbackThumb(format: DocumentFormat) {
  val badgeColor =
    when (format.category) {
      DocumentCategory.PDF -> BadgePdfRed
      DocumentCategory.DOC -> BadgeDocBlue
      DocumentCategory.XLS -> BadgeXlsGreen
      DocumentCategory.PPT -> BadgePptOrange
      DocumentCategory.OFD -> BadgeOfdPurple
      DocumentCategory.TXT,
      DocumentCategory.ALL -> BadgeTxtSlate
    }

  Column(
    modifier = Modifier.fillMaxSize().padding(4.dp),
    verticalArrangement = Arrangement.SpaceBetween,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(top = 4.dp, start = 2.dp, end = 2.dp),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Box(Modifier.fillMaxWidth(0.75f).height(2.dp).background(Color(0xFFD0D5DD)))
      Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0xFFE4E7EC)))
      Box(Modifier.fillMaxWidth(0.85f).height(2.dp).background(Color(0xFFE4E7EC)))
      Box(Modifier.fillMaxWidth(0.6f).height(2.dp).background(Color(0xFFE4E7EC)))
    }
    Surface(
      color = badgeColor,
      shape = RoundedCornerShape(3.dp),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(
        text = format.badgeLabel,
        color = Color.White,
        fontSize = 8.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier.padding(vertical = 2.dp, horizontal = 3.dp),
      )
    }
  }
}

@Composable
private fun StorageAccessBanner(
  onGrantAllFiles: () -> Unit,
  onAddSafFolder: () -> Unit,
  onDismiss: () -> Unit,
) {
  val docsColors = LocalDocsColors.current

  Surface(
    color = docsColors.surfaceCard,
    shape = RoundedCornerShape(12.dp),
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp)
        .border(0.8.dp, docsColors.border, RoundedCornerShape(12.dp)),
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Enable Local Storage Scan",
          style = MaterialTheme.typography.titleSmall,
          color = docsColors.primaryText,
        )
        IconButton(onClick = onDismiss) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Dismiss",
            tint = docsColors.secondaryText,
            modifier = Modifier.size(18.dp),
          )
        }
      }
      Text(
        text =
          "Allow file access or add a folder via Storage Access Framework to automatically list PDF, Word, Excel, PowerPoint, OFD, and Text files.",
        style = MaterialTheme.typography.bodySmall,
        color = docsColors.secondaryText,
      )
      Spacer(modifier = Modifier.height(10.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(
          onClick = onGrantAllFiles,
          colors = ButtonDefaults.outlinedButtonColors(contentColor = docsColors.accent),
        ) {
          Text("Grant Access")
        }
        OutlinedButton(
          onClick = onAddSafFolder,
          colors = ButtonDefaults.outlinedButtonColors(contentColor = docsColors.primaryText),
        ) {
          Text("Select Folder")
        }
      }
    }
  }
}

@Composable
private fun EmptyDocumentsState(
  isSearching: Boolean,
  hasAllFilesAccess: Boolean,
  onRequestStorageAccess: () -> Unit,
  onPickSafFolder: () -> Unit,
  onPickSafDocument: () -> Unit,
  onRefresh: () -> Unit,
) {
  val docsColors = LocalDocsColors.current

  Column(
    modifier = Modifier.fillMaxSize().padding(32.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
      imageVector = Icons.Rounded.Description,
      contentDescription = null,
      tint = docsColors.secondaryText,
      modifier = Modifier.size(56.dp),
    )
    Spacer(modifier = Modifier.height(14.dp))
    Text(
      text = if (isSearching) "No matching documents" else "No documents found",
      style = MaterialTheme.typography.titleMedium,
      color = docsColors.primaryText,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
      text =
        if (isSearching) {
          "Try a different filename or switch back to the All tab."
        } else if (!hasAllFilesAccess) {
          "Grant storage access or open a folder/document to browse your local files."
        } else {
          "Supported formats: PDF, DOC/DOCX, XLS/XLSX, PPT/PPTX, ODT/ODS/ODP, OFD, RTF, TXT."
        },
      style = MaterialTheme.typography.bodySmall,
      color = docsColors.secondaryText,
    )
    Spacer(modifier = Modifier.height(18.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      if (!hasAllFilesAccess && !isSearching) {
        OutlinedButton(onClick = onRequestStorageAccess) {
          Text("Grant Access", color = docsColors.accent)
        }
      }
      OutlinedButton(onClick = onPickSafFolder) {
        Text("Add Folder", color = docsColors.primaryText)
      }
      OutlinedButton(onClick = if (isSearching) onRefresh else onPickSafDocument) {
        Text(
          text = if (isSearching) "Rescan" else "Open File",
          color = docsColors.primaryText,
        )
      }
    }
  }
}

@Composable
private fun DocumentActionsDialog(
  doc: DocumentItem,
  onDismiss: () -> Unit,
  onOpen: () -> Unit,
  onShare: () -> Unit,
  onPrint: () -> Unit,
  onRename: () -> Unit,
  onDelete: () -> Unit,
  onDetails: () -> Unit,
) {
  val docsColors = LocalDocsColors.current
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = docsColors.surfaceElevated,
    titleContentColor = docsColors.primaryText,
    title = { Text(doc.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    text = {
      Column {
        DialogActionRow(Icons.Rounded.Description, "Open in Docs View", onOpen)
        DialogActionRow(Icons.Outlined.Share, "Share", onShare)
        DialogActionRow(Icons.Outlined.Print, "Print", onPrint)
        DialogActionRow(Icons.Outlined.DriveFileRenameOutline, "Rename", onRename)
        DialogActionRow(Icons.Outlined.Info, "Details", onDetails)
        DialogActionRow(Icons.Outlined.Delete, "Delete", onDelete)
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text("Close", color = docsColors.accent)
      }
    },
  )
}

@Composable
private fun DialogActionRow(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  onClick: () -> Unit,
) {
  val docsColors = LocalDocsColors.current
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(8.dp))
        .clickable(onClick = onClick)
        .padding(horizontal = 8.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(icon, contentDescription = null, tint = docsColors.primaryText, modifier = Modifier.size(20.dp))
    Spacer(modifier = Modifier.width(14.dp))
    Text(text = label, style = MaterialTheme.typography.bodyLarge, color = docsColors.primaryText)
  }
}

@Composable
private fun TextInputDialog(
  title: String,
  initialValue: String,
  placeholder: String,
  confirmLabel: String,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
) {
  val docsColors = LocalDocsColors.current
  var value by remember(initialValue) { mutableStateOf(initialValue) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = docsColors.surfaceElevated,
    titleContentColor = docsColors.primaryText,
    title = { Text(title) },
    text = {
      OutlinedTextField(
        value = value,
        onValueChange = { value = it },
        singleLine = true,
        placeholder = { Text(placeholder, color = docsColors.secondaryText) },
        modifier = Modifier.fillMaxWidth().testTag("dialog_text_input"),
      )
    },
    confirmButton = {
      TextButton(
        onClick = { if (value.isNotBlank()) onConfirm(value.trim()) },
        enabled = value.isNotBlank(),
      ) {
        Text(confirmLabel, color = docsColors.accent)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancel", color = docsColors.secondaryText)
      }
    },
  )
}

@Composable
private fun ConfirmDeleteDialog(
  title: String,
  message: String,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  val docsColors = LocalDocsColors.current
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = docsColors.surfaceElevated,
    titleContentColor = docsColors.primaryText,
    textContentColor = docsColors.secondaryText,
    title = { Text(title) },
    text = { Text(message) },
    confirmButton = {
      TextButton(onClick = onConfirm) {
        Text("Delete", color = MaterialTheme.colorScheme.error)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancel", color = docsColors.secondaryText)
      }
    },
  )
}

@Composable
fun DocumentDetailsDialog(doc: DocumentItem, onDismiss: () -> Unit) {
  val docsColors = LocalDocsColors.current
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = docsColors.surfaceElevated,
    titleContentColor = docsColors.primaryText,
    textContentColor = docsColors.primaryText,
    title = { Text("Document Details") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DetailLine("Name", doc.name)
        DetailLine("Format", "${doc.format.badgeLabel} (.${doc.format.extension})")
        DetailLine("Size", FormatUtils.formatFileSize(doc.sizeBytes))
        DetailLine("Modified", FormatUtils.formatRelativeOrDate(doc.lastModified))
        DetailLine("Location", doc.filePath ?: doc.folderName.ifEmpty { "Device Storage" })
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text("OK", color = docsColors.accent)
      }
    },
  )
}

@Composable
private fun DetailLine(label: String, value: String) {
  val docsColors = LocalDocsColors.current
  Column {
    Text(text = label, style = MaterialTheme.typography.labelSmall, color = docsColors.secondaryText)
    Text(text = value, style = MaterialTheme.typography.bodyMedium, color = docsColors.primaryText)
  }
}

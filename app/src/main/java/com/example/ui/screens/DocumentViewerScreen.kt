package com.example.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.WidthFull
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.engine.LoadedDocumentContent
import com.example.engine.PageCanvasRenderer
import com.example.engine.ParsedSpreadsheet
import com.example.engine.VisualPageSource
import com.example.model.DocumentItem
import com.example.ui.theme.LocalDocsColors
import com.example.viewmodel.ViewerUiState
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ViewerFitMode {
  FIT_WIDTH,
  FIT_SCREEN,
}

@Composable
fun DocumentViewerScreen(
  viewerState: ViewerUiState,
  onBack: () -> Unit,
  onShare: (DocumentItem) -> Unit,
  onPrint: (DocumentItem, LoadedDocumentContent?) -> Unit,
  onRenderPdfPage: suspend (Int, Int) -> Bitmap?,
) {
  BackHandler { onBack() }

  val docsColors = LocalDocsColors.current
  val currentDoc =
    when (viewerState) {
      is ViewerUiState.Loading -> viewerState.document
      is ViewerUiState.Ready -> viewerState.document
      is ViewerUiState.Error -> viewerState.document
      ViewerUiState.Idle -> return
    }
  val loadedContent = (viewerState as? ViewerUiState.Ready)?.content

  var fitMode by remember { mutableStateOf(ViewerFitMode.FIT_WIDTH) }
  var zoomScale by remember { mutableFloatStateOf(1f) }
  var panOffset by remember { mutableStateOf(Offset.Zero) }
  var showMoreMenu by remember { mutableStateOf(false) }
  var showDetailsDialog by remember { mutableStateOf(false) }
  var showGoToPageDialog by remember { mutableStateOf(false) }

  val listState = rememberLazyListState()
  val coroutineScope = rememberCoroutineScope()

  val totalPages =
    when (loadedContent) {
      is LoadedDocumentContent.Pdf -> loadedContent.pageCount
      is LoadedDocumentContent.VisualPages -> loadedContent.pages.size
      else -> 0
    }

  val currentPageIndex by remember {
    derivedStateOf {
      val firstVisible = listState.firstVisibleItemIndex
      firstVisible.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
    }
  }

  Scaffold(
    containerColor = docsColors.viewerCanvas,
    topBar = {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .background(docsColors.background)
            .windowInsetsPadding(WindowInsets.statusBars),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("viewer_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = stringResource(R.string.action_back),
              tint = docsColors.primaryText,
            )
          }

          Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(
              text = currentDoc.name,
              style = MaterialTheme.typography.titleMedium,
              color = docsColors.primaryText,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text =
                if (totalPages > 0) "${currentDoc.format.badgeLabel}  •  $totalPages pages"
                else currentDoc.format.badgeLabel,
              style = MaterialTheme.typography.bodySmall,
              color = docsColors.secondaryText,
              maxLines = 1,
            )
          }

          IconButton(
            onClick = { onShare(currentDoc) },
            modifier = Modifier.testTag("viewer_share_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Share,
              contentDescription = stringResource(R.string.action_share),
              tint = docsColors.primaryText,
            )
          }

          IconButton(
            onClick = { onPrint(currentDoc, loadedContent) },
            modifier = Modifier.testTag("viewer_print_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Print,
              contentDescription = stringResource(R.string.action_print),
              tint = docsColors.primaryText,
            )
          }

          Box {
            IconButton(
              onClick = { showMoreMenu = true },
              modifier = Modifier.testTag("viewer_more_button"),
            ) {
              Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.action_more),
                tint = docsColors.primaryText,
              )
            }

            DropdownMenu(
              expanded = showMoreMenu,
              onDismissRequest = { showMoreMenu = false },
              containerColor = docsColors.surfaceElevated,
            ) {
              DropdownMenuItem(
                text = { Text("Fit to Width", color = docsColors.primaryText) },
                leadingIcon = {
                  Icon(Icons.Rounded.WidthFull, null, tint = docsColors.primaryText)
                },
                onClick = {
                  showMoreMenu = false
                  fitMode = ViewerFitMode.FIT_WIDTH
                  zoomScale = 1f
                  panOffset = Offset.Zero
                },
              )
              DropdownMenuItem(
                text = { Text("Fit to Screen", color = docsColors.primaryText) },
                leadingIcon = {
                  Icon(Icons.Outlined.FitScreen, null, tint = docsColors.primaryText)
                },
                onClick = {
                  showMoreMenu = false
                  fitMode = ViewerFitMode.FIT_SCREEN
                  zoomScale = 1f
                  panOffset = Offset.Zero
                },
              )
              DropdownMenuItem(
                text = { Text("Reset Zoom", color = docsColors.primaryText) },
                leadingIcon = {
                  Icon(Icons.Rounded.ZoomOutMap, null, tint = docsColors.primaryText)
                },
                onClick = {
                  showMoreMenu = false
                  zoomScale = 1f
                  panOffset = Offset.Zero
                },
              )
              if (totalPages > 1) {
                DropdownMenuItem(
                  text = { Text("Go to Page", color = docsColors.primaryText) },
                  onClick = {
                    showMoreMenu = false
                    showGoToPageDialog = true
                  },
                )
              }
              HorizontalDivider(color = docsColors.separator)
              DropdownMenuItem(
                text = { Text("Document Details", color = docsColors.primaryText) },
                leadingIcon = {
                  Icon(Icons.Outlined.Info, null, tint = docsColors.primaryText)
                },
                onClick = {
                  showMoreMenu = false
                  showDetailsDialog = true
                },
              )
            }
          }
        }
        HorizontalDivider(thickness = 0.5.dp, color = docsColors.separator)
      }
    },
  ) { innerPadding ->
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .background(docsColors.viewerCanvas)
          .padding(innerPadding)
          .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
      when (viewerState) {
        is ViewerUiState.Loading -> {
          Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            CircularProgressIndicator(color = docsColors.accent)
            Spacer(modifier = Modifier.height(14.dp))
            Text(
              text = "Opening ${viewerState.document.name}…",
              style = MaterialTheme.typography.bodyMedium,
              color = docsColors.secondaryText,
            )
          }
        }
        is ViewerUiState.Error -> {
          Column(
            modifier = Modifier.align(Alignment.Center).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text(
              text = "Unable to display document",
              style = MaterialTheme.typography.titleMedium,
              color = docsColors.primaryText,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
              text = viewerState.message,
              style = MaterialTheme.typography.bodySmall,
              color = docsColors.secondaryText,
              textAlign = TextAlign.Center,
            )
          }
        }
        is ViewerUiState.Ready -> {
          when (val content = viewerState.content) {
            is LoadedDocumentContent.Pdf -> {
              PagedZoomableViewer(
                pageCount = content.pageCount,
                fitMode = fitMode,
                zoomScale = zoomScale,
                panOffset = panOffset,
                listState = listState,
                onTransformChange = { newScale, newOffset ->
                  zoomScale = newScale
                  panOffset = newOffset
                },
                pageAspectRatio = { 1f / 1.414f },
                renderPage = { index, widthPx -> onRenderPdfPage(index, widthPx) },
              )
            }
            is LoadedDocumentContent.VisualPages -> {
              PagedZoomableViewer(
                pageCount = content.pages.size,
                fitMode = fitMode,
                zoomScale = zoomScale,
                panOffset = panOffset,
                listState = listState,
                onTransformChange = { newScale, newOffset ->
                  zoomScale = newScale
                  panOffset = newOffset
                },
                pageAspectRatio = { idx ->
                  val src = content.pages[idx]
                  src.width.toFloat() / src.height.coerceAtLeast(1)
                },
                renderPage = { idx, widthPx ->
                  withContext(Dispatchers.Default) {
                    when (val src = content.pages[idx]) {
                      is VisualPageSource.WordPage ->
                        PageCanvasRenderer.renderDocumentPageBitmap(src.page, widthPx)
                      is VisualPageSource.SlidePage ->
                        PageCanvasRenderer.renderSlideBitmap(src.slide, src.totalSlides, widthPx)
                      is VisualPageSource.OfdPageSource ->
                        PageCanvasRenderer.renderOfdPageBitmap(src.page, widthPx)
                    }
                  }
                },
              )
            }
            is LoadedDocumentContent.Spreadsheet -> {
              SpreadsheetViewer(
                workbook = content.workbook,
                fitMode = fitMode,
                zoomScale = zoomScale,
                onZoomChange = { zoomScale = it },
                onToggleFitMode = {
                  fitMode =
                    if (fitMode == ViewerFitMode.FIT_WIDTH) ViewerFitMode.FIT_SCREEN
                    else ViewerFitMode.FIT_WIDTH
                },
              )
            }
          }

          // Floating Page & Fit Toolbar for paged documents
          if (totalPages > 0) {
            ViewerBottomControlPill(
              currentPage = currentPageIndex + 1,
              totalPages = totalPages,
              fitMode = fitMode,
              zoomScale = zoomScale,
              onPrevPage = {
                val target = (currentPageIndex - 1).coerceAtLeast(0)
                coroutineScope.launch { listState.animateScrollToItem(target) }
              },
              onNextPage = {
                val target = (currentPageIndex + 1).coerceAtMost(totalPages - 1)
                coroutineScope.launch { listState.animateScrollToItem(target) }
              },
              onPageIndicatorClick = {
                if (totalPages > 1) showGoToPageDialog = true
              },
              onToggleFitMode = {
                fitMode =
                  if (fitMode == ViewerFitMode.FIT_WIDTH) ViewerFitMode.FIT_SCREEN
                  else ViewerFitMode.FIT_WIDTH
                zoomScale = 1f
                panOffset = Offset.Zero
              },
              modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            )
          }
        }
        ViewerUiState.Idle -> {}
      }
    }
  }

  if (showDetailsDialog) {
    DocumentDetailsDialog(doc = currentDoc, onDismiss = { showDetailsDialog = false })
  }

  if (showGoToPageDialog && totalPages > 1) {
    var pageInput by remember { mutableStateOf((currentPageIndex + 1).toString()) }
    AlertDialog(
      onDismissRequest = { showGoToPageDialog = false },
      containerColor = docsColors.surfaceElevated,
      titleContentColor = docsColors.primaryText,
      title = { Text("Go to Page (1–$totalPages)") },
      text = {
        OutlinedTextField(
          value = pageInput,
          onValueChange = { txt -> pageInput = txt.filter { it.isDigit() } },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          singleLine = true,
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            val target = pageInput.toIntOrNull()?.minus(1)?.coerceIn(0, totalPages - 1)
            showGoToPageDialog = false
            if (target != null) {
              coroutineScope.launch { listState.scrollToItem(target) }
            }
          },
        ) {
          Text("Go", color = docsColors.accent)
        }
      },
      dismissButton = {
        TextButton(onClick = { showGoToPageDialog = false }) {
          Text("Cancel", color = docsColors.secondaryText)
        }
      },
    )
  }
}

@Composable
private fun PagedZoomableViewer(
  pageCount: Int,
  fitMode: ViewerFitMode,
  zoomScale: Float,
  panOffset: Offset,
  listState: androidx.compose.foundation.lazy.LazyListState,
  onTransformChange: (Float, Offset) -> Unit,
  pageAspectRatio: (Int) -> Float,
  renderPage: suspend (Int, Int) -> Bitmap?,
) {
  val docsColors = LocalDocsColors.current
  val density = LocalDensity.current
  val latestZoom by androidx.compose.runtime.rememberUpdatedState(zoomScale)
  val latestPan by androidx.compose.runtime.rememberUpdatedState(panOffset)

  BoxWithConstraints(
    modifier =
      Modifier
        .fillMaxSize()
        .clipToBounds()
        .pointerInput(Unit) {
          detectTapGestures(
            onDoubleTap = {
              if (latestZoom > 1.15f) {
                onTransformChange(1f, Offset.Zero)
              } else {
                onTransformChange(2.2f, Offset.Zero)
              }
            },
          )
        }
        .pointerInput(Unit) {
          awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
              val event = awaitPointerEvent()
              val pointerCount = event.changes.count { it.pressed }
              val curZoom = latestZoom
              val curPan = latestPan
              if (pointerCount >= 2 || curZoom > 1.03f) {
                val zoomChange = event.calculateZoom()
                val panChange = event.calculatePan()
                if (zoomChange != 1f || panChange != Offset.Zero) {
                  val nextScale = (curZoom * zoomChange).coerceIn(1f, 4f)
                  val maxPanX = size.width * (nextScale - 1f) / 2f
                  val maxPanY = size.height * (nextScale - 1f) / 2f
                  val nextOffset =
                    if (nextScale <= 1.01f) {
                      Offset.Zero
                    } else {
                      Offset(
                        x = (curPan.x + panChange.x).coerceIn(-maxPanX, maxPanX),
                        y = (curPan.y + panChange.y).coerceIn(-maxPanY, maxPanY),
                      )
                    }
                  if (pointerCount >= 2 || abs(panChange.x) > 0.5f || curZoom > 1.03f) {
                    event.changes.forEach { it.consume() }
                  }
                  onTransformChange(nextScale, nextOffset)
                }
              }
            } while (event.changes.any { it.pressed })
          }
        },
  ) {
    val viewportW = maxWidth
    val viewportH = maxHeight
    val renderWidthPx =
      with(density) { (viewportW.toPx() * zoomScale.coerceAtMost(2.2f)).toInt().coerceIn(720, 2000) }

    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .graphicsLayer {
            scaleX = zoomScale
            scaleY = zoomScale
            translationX = panOffset.x
            translationY = panOffset.y
          },
    ) {
      LazyColumn(
        state = listState,
        userScrollEnabled = zoomScale <= 1.05f,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize(),
      ) {
        itemsIndexed(
          items = List(pageCount) { it },
          key = { _, index -> index },
        ) { index, _ ->
          val aspect = pageAspectRatio(index).coerceIn(0.4f, 2.5f)
          val pageWidth =
            when (fitMode) {
              ViewerFitMode.FIT_WIDTH -> viewportW - 24.dp
              ViewerFitMode.FIT_SCREEN -> {
                val maxByHeight = (viewportH - 96.dp) * aspect
                min(viewportW - 24.dp, maxByHeight).coerceAtLeast(160.dp)
              }
            }

          val bitmap by
            produceState<Bitmap?>(initialValue = null, key1 = index, key2 = renderWidthPx) {
              value = renderPage(index, renderWidthPx)
            }

          Surface(
            color = Color.White,
            shape = RoundedCornerShape(4.dp),
            tonalElevation = 2.dp,
            shadowElevation = 2.dp,
            modifier = Modifier.width(pageWidth).aspectRatio(aspect),
          ) {
            val bmp = bitmap
            if (bmp != null) {
              Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Page ${index + 1}",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
              )
            } else {
              Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                  color = docsColors.accent,
                  modifier = Modifier.size(24.dp),
                  strokeWidth = 2.dp,
                )
              }
            }
          }
        }
        item { Spacer(modifier = Modifier.height(64.dp)) }
      }
    }
  }
}

@Composable
private fun SpreadsheetViewer(
  workbook: ParsedSpreadsheet,
  fitMode: ViewerFitMode,
  zoomScale: Float,
  onZoomChange: (Float) -> Unit,
  onToggleFitMode: () -> Unit,
) {
  val docsColors = LocalDocsColors.current
  var activeSheetIdx by remember { mutableIntStateOf(0) }
  val sheet = workbook.sheets.getOrElse(activeSheetIdx) { workbook.sheets.first() }
  val horizScroll = rememberScrollState()

  val effectiveZoom = zoomScale.coerceIn(0.65f, 2.5f)
  val latestZoom by androidx.compose.runtime.rememberUpdatedState(effectiveZoom)
  val baseCellWidth = if (fitMode == ViewerFitMode.FIT_SCREEN) 84.dp else 118.dp
  val cellWidth = baseCellWidth * effectiveZoom
  val rowNumWidth = 42.dp * effectiveZoom
  val cellHeight = 36.dp * effectiveZoom
  val fontSize = (12.5f * effectiveZoom).coerceIn(9f, 22f).sp

  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .pointerInput(Unit) {
          detectTapGestures(
            onDoubleTap = {
              onZoomChange(if (latestZoom > 1.2f) 1f else 1.75f)
            },
          )
        }
        .pointerInput(Unit) {
          awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
              val event = awaitPointerEvent()
              if (event.changes.count { it.pressed } >= 2) {
                val zoom = event.calculateZoom()
                if (zoom != 1f) {
                  event.changes.forEach { it.consume() }
                  onZoomChange((latestZoom * zoom).coerceIn(0.65f, 2.5f))
                }
              }
            } while (event.changes.any { it.pressed })
          }
        },
  ) {
    // Spreadsheet Grid
    Box(modifier = Modifier.weight(1f).fillMaxWidth().horizontalScroll(horizScroll)) {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 12.dp),
      ) {
        // Column Letter Header Row (A, B, C...)
        item(key = "col_headers") {
          Row(modifier = Modifier.background(docsColors.surfaceElevated)) {
            Box(
              modifier =
                Modifier
                  .width(rowNumWidth)
                  .height(cellHeight)
                  .border(0.5.dp, docsColors.separator),
              contentAlignment = Alignment.Center,
            ) {
              Text("#", fontSize = fontSize, color = docsColors.secondaryText)
            }
            for (c in 0 until sheet.columnCount) {
              Box(
                modifier =
                  Modifier
                    .width(cellWidth)
                    .height(cellHeight)
                    .border(0.5.dp, docsColors.separator),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = columnLetter(c),
                  fontSize = fontSize,
                  fontWeight = FontWeight.SemiBold,
                  color = docsColors.primaryText,
                )
              }
            }
          }
        }

        itemsIndexed(sheet.rows) { rowIdx, rowCells ->
          val rowBg =
            if (rowIdx == 0) docsColors.surfaceCard else docsColors.background
          Row(modifier = Modifier.background(rowBg)) {
            Box(
              modifier =
                Modifier
                  .width(rowNumWidth)
                  .height(cellHeight)
                  .background(docsColors.surfaceElevated)
                  .border(0.5.dp, docsColors.separator),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = "${rowIdx + 1}",
                fontSize = fontSize,
                color = docsColors.secondaryText,
              )
            }
            for (c in 0 until sheet.columnCount) {
              val value = rowCells.getOrElse(c) { "" }
              Box(
                modifier =
                  Modifier
                    .width(cellWidth)
                    .height(cellHeight)
                    .border(0.5.dp, docsColors.separator)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart,
              ) {
                Text(
                  text = value,
                  fontSize = fontSize,
                  fontWeight = if (rowIdx == 0) FontWeight.SemiBold else FontWeight.Normal,
                  color = docsColors.primaryText,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }
    }

    // Bottom Sheet Selector + Fit Toggle Bar
    HorizontalDivider(thickness = 0.5.dp, color = docsColors.separator)
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .background(docsColors.background)
          .padding(horizontal = 8.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      LazyRow(
        modifier = Modifier.weight(1f),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        itemsIndexed(workbook.sheets) { idx, s ->
          val selected = idx == activeSheetIdx
          Surface(
            color = if (selected) docsColors.accent.copy(alpha = 0.16f) else Color.Transparent,
            shape = RoundedCornerShape(8.dp),
            modifier =
              Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { activeSheetIdx = idx }
                .padding(horizontal = 12.dp, vertical = 10.dp),
          ) {
            Text(
              text = s.name,
              style = MaterialTheme.typography.labelLarge,
              color = if (selected) docsColors.accent else docsColors.secondaryText,
            )
          }
        }
      }
      IconButton(onClick = onToggleFitMode) {
        Icon(
          imageVector =
            if (fitMode == ViewerFitMode.FIT_WIDTH) Icons.Outlined.FitScreen
            else Icons.Rounded.WidthFull,
          contentDescription = "Toggle Fit Mode",
          tint = docsColors.primaryText,
        )
      }
    }
  }
}

@Composable
private fun ViewerBottomControlPill(
  currentPage: Int,
  totalPages: Int,
  fitMode: ViewerFitMode,
  zoomScale: Float,
  onPrevPage: () -> Unit,
  onNextPage: () -> Unit,
  onPageIndicatorClick: () -> Unit,
  onToggleFitMode: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val docsColors = LocalDocsColors.current

  Surface(
    color = docsColors.surfaceElevated.copy(alpha = 0.94f),
    shape = RoundedCornerShape(24.dp),
    shadowElevation = 6.dp,
    modifier =
      modifier.border(0.8.dp, docsColors.border, RoundedCornerShape(24.dp)),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(
        onClick = onPrevPage,
        enabled = currentPage > 1,
      ) {
        Icon(
          imageVector = Icons.Rounded.ChevronLeft,
          contentDescription = "Previous page",
          tint = if (currentPage > 1) docsColors.primaryText else docsColors.secondaryText,
        )
      }

      Text(
        text = "$currentPage / $totalPages",
        style = MaterialTheme.typography.labelLarge,
        color = docsColors.primaryText,
        modifier =
          Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onPageIndicatorClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .testTag("page_indicator"),
      )

      IconButton(
        onClick = onNextPage,
        enabled = currentPage < totalPages,
      ) {
        Icon(
          imageVector = Icons.Rounded.ChevronRight,
          contentDescription = "Next page",
          tint = if (currentPage < totalPages) docsColors.primaryText else docsColors.secondaryText,
        )
      }

      Spacer(modifier = Modifier.width(2.dp))

      IconButton(
        onClick = onToggleFitMode,
        modifier = Modifier.testTag("viewer_fit_toggle"),
      ) {
        Icon(
          imageVector =
            if (fitMode == ViewerFitMode.FIT_WIDTH) Icons.Outlined.FitScreen
            else Icons.Rounded.WidthFull,
          contentDescription =
            if (fitMode == ViewerFitMode.FIT_WIDTH) "Fit to Screen" else "Fit to Width",
          tint = docsColors.accent,
        )
      }

      if (zoomScale > 1.05f) {
        Text(
          text = "${(zoomScale * 100).toInt()}%",
          style = MaterialTheme.typography.labelSmall,
          color = docsColors.secondaryText,
          modifier = Modifier.padding(end = 10.dp),
        )
      }
    }
  }
}

private fun columnLetter(index: Int): String {
  var n = index
  val sb = StringBuilder()
  while (n >= 0) {
    sb.append(('A' + (n % 26)))
    n = n / 26 - 1
  }
  return sb.reverse().toString()
}

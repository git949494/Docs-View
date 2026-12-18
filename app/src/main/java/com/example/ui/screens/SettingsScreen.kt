package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.LocalDocsColors

@Composable
fun SettingsScreen(
  currentTheme: AppThemeMode,
  hasAllFilesAccess: Boolean,
  safTreeUris: Set<String>,
  onSelectTheme: (AppThemeMode) -> Unit,
  onRefreshAllDocuments: () -> Unit,
  onManageStoragePermissions: () -> Unit,
  onAddSafFolder: () -> Unit,
  onRemoveSafFolder: (String) -> Unit,
  onBack: () -> Unit,
) {
  BackHandler { onBack() }

  val docsColors = LocalDocsColors.current
  var showAboutDialog by remember { mutableStateOf(false) }
  var showPermissionsDialog by remember { mutableStateOf(false) }

  Scaffold(
    containerColor = docsColors.background,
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
            modifier = Modifier.testTag("settings_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = stringResource(R.string.action_back),
              tint = docsColors.primaryText,
            )
          }
          Text(
            text = stringResource(R.string.action_settings),
            style = MaterialTheme.typography.titleLarge,
            color = docsColors.primaryText,
          )
        }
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
            .widthIn(max = 640.dp)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp),
      ) {
        SectionHeader("Theme Settings")

        // Exactly two themes: Classic Black & White
        ThemeOptionCard(
          mode = AppThemeMode.CLASSIC_BLACK,
          selected = currentTheme == AppThemeMode.CLASSIC_BLACK,
          swatchBg = Color(0xFF000000),
          swatchFg = Color(0xFFFFFFFF),
          onClick = { onSelectTheme(AppThemeMode.CLASSIC_BLACK) },
          modifier = Modifier.testTag("theme_classic_black"),
        )
        Spacer(modifier = Modifier.height(10.dp))
        ThemeOptionCard(
          mode = AppThemeMode.WHITE,
          selected = currentTheme == AppThemeMode.WHITE,
          swatchBg = Color(0xFFFFFFFF),
          swatchFg = Color(0xFF000000),
          onClick = { onSelectTheme(AppThemeMode.WHITE) },
          modifier = Modifier.testTag("theme_white"),
        )

        Spacer(modifier = Modifier.height(20.dp))
        HorizontalDivider(thickness = 0.5.dp, color = docsColors.separator)
        Spacer(modifier = Modifier.height(12.dp))

        SectionHeader("Library & Storage")

        SettingsActionRow(
          icon = Icons.Rounded.Refresh,
          title = "Refresh All Documents",
          subtitle = "Rescan internal storage, SD card, and linked SAF folders",
          onClick = onRefreshAllDocuments,
          modifier = Modifier.testTag("settings_refresh_docs"),
        )

        HorizontalDivider(
          thickness = 0.5.dp,
          color = docsColors.separator,
          modifier = Modifier.padding(start = 56.dp),
        )

        SettingsActionRow(
          icon = Icons.Outlined.Security,
          title = "Manage Storage Permissions",
          subtitle =
            if (hasAllFilesAccess) {
              "All files access granted • ${safTreeUris.size} SAF folders linked"
            } else {
              "Scoped access • ${safTreeUris.size} SAF folders linked"
            },
          onClick = { showPermissionsDialog = true },
          modifier = Modifier.testTag("settings_manage_permissions"),
        )

        Spacer(modifier = Modifier.height(20.dp))
        HorizontalDivider(thickness = 0.5.dp, color = docsColors.separator)
        Spacer(modifier = Modifier.height(12.dp))

        SectionHeader("About")

        SettingsActionRow(
          icon = Icons.Outlined.Info,
          title = "About Docs View",
          subtitle = "Offline-first private document manager and built-in viewer",
          onClick = { showAboutDialog = true },
          modifier = Modifier.testTag("settings_about"),
        )

        HorizontalDivider(
          thickness = 0.5.dp,
          color = docsColors.separator,
          modifier = Modifier.padding(start = 56.dp),
        )

        SettingsActionRow(
          icon = Icons.Outlined.Folder,
          title = "App Version",
          subtitle = "Version ${BuildConfig.VERSION_NAME}",
          onClick = null,
        )
      }
    }
  }

  if (showAboutDialog) {
    AlertDialog(
      onDismissRequest = { showAboutDialog = false },
      containerColor = docsColors.surfaceElevated,
      titleContentColor = docsColors.primaryText,
      textContentColor = docsColors.secondaryText,
      title = { Text("About Docs View") },
      text = {
        Text(
          "Docs View is a fast, offline-first document manager and viewer supporting PDF, DOC/DOCX, XLS/XLSX, PPT/PPTX, ODT/ODS/ODP, OFD, RTF, and TXT files.\n\nAll scanning, thumbnail generation, and document rendering happen strictly on your device—no documents are ever uploaded to any server.",
        )
      },
      confirmButton = {
        TextButton(onClick = { showAboutDialog = false }) {
          Text("OK", color = docsColors.accent)
        }
      },
    )
  }

  if (showPermissionsDialog) {
    AlertDialog(
      onDismissRequest = { showPermissionsDialog = false },
      containerColor = docsColors.surfaceElevated,
      titleContentColor = docsColors.primaryText,
      textContentColor = docsColors.primaryText,
      title = { Text("Manage Storage Permissions") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(
            text =
              if (hasAllFilesAccess) {
                "All Files Access is currently enabled. Docs View can scan internal storage and SD cards automatically."
              } else {
                "Grant All Files Access in Android Settings to automatically scan all folders across internal storage and SD cards, or link specific folders using SAF."
              },
            style = MaterialTheme.typography.bodySmall,
            color = docsColors.secondaryText,
          )

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onManageStoragePermissions) {
              Text(
                text = if (hasAllFilesAccess) "Open System Settings" else "Grant All Files",
                color = docsColors.accent,
              )
            }
            OutlinedButton(onClick = onAddSafFolder) {
              Icon(
                imageVector = Icons.Outlined.CreateNewFolder,
                contentDescription = null,
                tint = docsColors.primaryText,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Add SAF Folder", color = docsColors.primaryText)
            }
          }

          if (safTreeUris.isNotEmpty()) {
            HorizontalDivider(color = docsColors.separator)
            Text(
              text = "Linked SAF Folders",
              style = MaterialTheme.typography.labelMedium,
              color = docsColors.secondaryText,
            )
            safTreeUris.forEach { uriStr ->
              val label = Uri.parse(uriStr).lastPathSegment ?: uriStr
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = label,
                  style = MaterialTheme.typography.bodySmall,
                  color = docsColors.primaryText,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onRemoveSafFolder(uriStr) }) {
                  Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = "Remove folder",
                    tint = docsColors.secondaryText,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showPermissionsDialog = false }) {
          Text("Done", color = docsColors.accent)
        }
      },
    )
  }
}

@Composable
private fun SectionHeader(title: String) {
  val docsColors = LocalDocsColors.current
  Text(
    text = title,
    style = MaterialTheme.typography.labelLarge,
    color = docsColors.accent,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
  )
}

@Composable
private fun ThemeOptionCard(
  mode: AppThemeMode,
  selected: Boolean,
  swatchBg: Color,
  swatchFg: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val docsColors = LocalDocsColors.current
  val borderColor = if (selected) docsColors.accent else docsColors.border

  Surface(
    color = docsColors.surfaceCard,
    shape = RoundedCornerShape(12.dp),
    modifier =
      modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
        .clip(RoundedCornerShape(12.dp))
        .border(if (selected) 1.5.dp else 0.8.dp, borderColor, RoundedCornerShape(12.dp))
        .clickable(onClick = onClick),
  ) {
    Row(
      modifier = Modifier.padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      // Theme swatch preview
      Box(
        modifier =
          Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(swatchBg)
            .border(1.dp, docsColors.border, CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "Aa",
          color = swatchFg,
          fontWeight = FontWeight.SemiBold,
          style = MaterialTheme.typography.labelLarge,
        )
      }

      Spacer(modifier = Modifier.width(14.dp))

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = mode.displayName,
          style = MaterialTheme.typography.titleMedium,
          color = docsColors.primaryText,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = mode.description,
          style = MaterialTheme.typography.bodySmall,
          color = docsColors.secondaryText,
        )
      }

      Spacer(modifier = Modifier.width(8.dp))

      Icon(
        imageVector =
          if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
        contentDescription = null,
        tint = if (selected) docsColors.accent else docsColors.secondaryText,
        modifier = Modifier.size(22.dp),
      )
    }
  }
}

@Composable
private fun SettingsActionRow(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  subtitle: String,
  onClick: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val docsColors = LocalDocsColors.current
  val rowModifier =
    if (onClick != null) {
      modifier.fillMaxWidth().clickable(onClick = onClick)
    } else {
      modifier.fillMaxWidth()
    }

  Row(
    modifier = rowModifier.padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = docsColors.primaryText,
      modifier = Modifier.size(24.dp),
    )
    Spacer(modifier = Modifier.width(16.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Normal,
        color = docsColors.primaryText,
      )
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = docsColors.secondaryText,
      )
    }
  }
}

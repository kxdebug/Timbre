package voice.features.bookOverview.collections.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import voice.core.cloudDrive.CloudDriveMapping
import voice.core.ui.icons.VoiceIcons
import voice.features.bookOverview.R
import voice.features.bookOverview.collections.model.ShelfCollection
import voice.features.bookOverview.collections.model.ShelfTile
import voice.features.bookOverview.collections.model.tileKey
import voice.core.strings.R as StringsR

/**
 * A cloud directory is named "drive/folder" so the row tells which drive a
 * folder of the same name belongs to.
 */
@Composable
internal fun cloudTileTitle(mapping: CloudDriveMapping): String = "${cloudDriveShortName(mapping.providerId)}/${mapping.entry.name}"

/** The drive as it reads on a tile, e.g. 夸克. */
@Composable
internal fun cloudDriveShortName(providerId: String): String = when (providerId) {
  "webdav" -> "WebDAV"
  "quark" -> stringResource(StringsR.string.cloud_drive_short_quark)
  "baidu" -> stringResource(StringsR.string.cloud_drive_short_baidu)
  "tianyi" -> stringResource(StringsR.string.cloud_drive_short_tianyi)
  else -> stringResource(StringsR.string.cloud_drive_short_unknown)
}

/**
 * The one row that navigates the shelf: the main shelf tile, every folder, every
 * mapped cloud directory, and the shelf menu at its end.
 *
 * It is the same row on the main shelf and inside a folder, so opening a folder
 * or going back only moves the highlight - nothing jumps, nothing resizes. The
 * tiles follow the layout of the books: a list shelf shows the compact tile, a
 * grid shelf the full one.
 *
 * There is no back arrow on purpose: the main shelf tile and the right swipe
 * both leave the folder.
 */
@Composable
internal fun ShelfFolderBar(
  ui: ShelfCollectionsUi,
  counts: Map<String, Int>,
  mainCount: Int,
  compact: Boolean,
  modifier: Modifier = Modifier,
) {
  val tiles = ui.tiles
  val active = ui.activeFolder
  val row = rememberLazyListState()
  val tileKeys = remember(tiles) { tiles.map { it.key } }
  var previousKeys by remember { mutableStateOf(tileKeys) }
  LaunchedEffect(tileKeys) {
    val before = previousKeys
    previousKeys = tileKeys
    // A reordered list keeps the item that was first visible, so the folder that
    // moved to the front would stay scrolled out of sight and the new order
    // would look like it was never saved.
    if (before.size == tileKeys.size && before != tileKeys && before.toSet() == tileKeys.toSet()) {
      row.scrollToItem(0)
    }
  }
  val selectedIndex = if (active == null) 0 else tiles.indexOfFirst { it is ShelfTile.Folder && it.folder.id == active.id } + 1
  LaunchedEffect(active?.id, row) {
    if (active == null) return@LaunchedEffect
    withFrameNanos { }
    // A folder opened from somewhere else (a restored screen, a dialog) has to
    // be brought into view. Tapping a tile of this row never needs it, and the
    // row must not jump when a folder opens.
    if (row.layoutInfo.visibleItemsInfo.none { it.index == selectedIndex }) {
      row.animateScrollToItem(selectedIndex)
    }
  }
  Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
    LazyRow(
      state = row,
      modifier = Modifier.weight(1f).testTag("shelf-folder-tabs"),
      // The hidden main shelf slot still costs one arrangement gap, so the
      // padding gives it back: the first folder lines up with the books below.
      contentPadding = PaddingValues(start = if (active == null) 6.dp else 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      // The main shelf tile is the way back from a folder, so it only shows
      // inside one. It stays in the row at zero width instead of being added
      // and removed: the index of every folder tile stays the same, so the row
      // never has to jump, and the tile grows in smoothly.
      item(key = "main") {
        val tileWidth = folderTileWidth(compact)
        val width by animateDpAsState(
          targetValue = if (active != null) tileWidth else 0.dp,
          label = "shelf-main-tile-width",
        )
        val alpha by animateFloatAsState(
          targetValue = if (active != null) 1f else 0f,
          label = "shelf-main-tile-alpha",
        )
        // A zero-width slot still measures the tile inside it, and that tile is
        // a full card high: with no folder open the row reported that height
        // and left an empty band above the shelf. The slot keeps its place in
        // the row, it just has no content while there is nothing to show.
        if (active != null || width > 0.dp) {
          Box(Modifier.width(width).clipToBounds().graphicsLayer { this.alpha = alpha }) {
            FolderTabTile(
              ui = ui,
              folder = null,
              title = stringResource(R.string.shelf_collection_main),
              selected = false,
              count = mainCount,
              compact = compact,
              onClick = ui::close,
              // The tile keeps its own width while the slot around it grows: a
              // tile squeezed into the empty slot would wrap its text into a
              // column and make the whole row taller.
              modifier = Modifier.requiredWidth(tileWidth),
            )
          }
        }
      }
      items(tiles, key = { it.key }) { tile ->
        when (tile) {
          is ShelfTile.Folder -> FolderTabTile(
            ui = ui,
            folder = tile.folder,
            title = tile.folder.name,
            selected = tile.folder.id == active?.id,
            count = counts[tile.folder.id] ?: 0,
            compact = compact,
            onClick = { ui.open(tile.folder) },
          )
          is ShelfTile.Cloud -> CloudTabTile(
            ui = ui,
            mapping = tile.mapping,
            compact = compact,
          )
        }
      }
    }
    // The shelf menu belongs to the main shelf: inside a folder the slot stays
    // empty so the row keeps its place instead of shifting when it disappears.
    // Its top lines up with the top of the folder tiles, which sit below the
    // row's own content padding.
    if (active == null && tiles.isNotEmpty()) {
      ShelfFolderMenu(ui, Modifier.padding(top = 8.dp))
    } else {
      Spacer(Modifier.width(48.dp))
    }
  }
}

@Composable
private fun ShelfFolderMenu(
  ui: ShelfCollectionsUi,
  modifier: Modifier = Modifier,
) {
  var expanded by remember { mutableStateOf(false) }
  val tileCount = ui.tiles.size
  Box(modifier = modifier) {
    IconButton(onClick = { expanded = true }, enabled = ui.canMutate, modifier = Modifier.size(48.dp)) {
      Icon(VoiceIcons.MoreVert, stringResource(R.string.shelf_collection_more))
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      FolderMenuItem(R.string.shelf_menu_reorder, VoiceIcons.ViewList, enabled = tileCount > 1) {
        expanded = false
        ui.openReorder()
      }
      FolderMenuItem(R.string.shelf_menu_import, VoiceIcons.Download) {
        expanded = false
        ui.startBatchImport()
      }
      FolderMenuItem(R.string.shelf_menu_export, VoiceIcons.CollectionsBookmark) {
        expanded = false
        ui.startBatchExport()
      }
      FolderMenuItem(R.string.shelf_menu_move, VoiceIcons.ArrowForward) {
        expanded = false
        ui.startBatchMove()
      }
      FolderMenuItem(R.string.shelf_menu_merge, VoiceIcons.LibraryBooks) {
        expanded = false
        ui.startMerge()
      }
      HorizontalDivider()
      FolderMenuItem(R.string.shelf_collection_delete_many, VoiceIcons.Delete, destructive = true) {
        expanded = false
        ui.manageFolders()
      }
    }
  }
}

/** Width of a tile, shared by the slot that reveals it and the tile itself. */
private fun folderTileWidth(compact: Boolean) = if (compact) 152.dp else 136.dp

/**
 * One tile of the shelf row: the main shelf or a folder, with its book count.
 */
@Composable
private fun FolderTabTile(
  ui: ShelfCollectionsUi,
  folder: ShelfCollection?,
  title: String,
  selected: Boolean,
  count: Int,
  compact: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val drag = ui.drag
  val id = folder?.id
  val target = rememberShelfDropTarget(drag, id)
  val hovered = drag.isHovered(target)
  val highlighted = selected || hovered
  val haptics = LocalHapticFeedback.current
  ShelfTabTile(
    modifier = modifier,
    drag = drag,
    target = target,
    testTag = "shelf-folder-tab-${id ?: "main"}",
    title = title,
    subtitle = pluralStringResource(R.plurals.shelf_collection_book_count, count, count),
    selected = selected,
    highlighted = highlighted,
    compact = compact,
    onClick = onClick,
    onLongClickLabel = folder?.let { stringResource(R.string.shelf_collection_edit) },
    onLongClick = folder?.let {
      {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        // ui.edit answers when the folders are not ready, so a long press is
        // never dropped without a word
        ui.edit(it)
      }
    },
    cover = { tileModifier -> FolderTabCover(ui, folder, tileModifier) },
  )
}

/**
 * One mapped cloud directory in the shelf row. It looks and moves like a folder
 * tile, but it opens the drive instead of the shelf and it never takes books:
 * a dropped book is refused out loud instead of being silently ignored.
 */
@Composable
private fun CloudTabTile(
  ui: ShelfCollectionsUi,
  mapping: CloudDriveMapping,
  compact: Boolean,
) {
  val drag = ui.drag
  val key = mapping.tileKey
  val target = rememberShelfDropTarget(drag, key, acceptsBooks = false)
  val hovered = drag.isHovered(target)
  val haptics = LocalHapticFeedback.current
  ShelfTabTile(
    drag = drag,
    target = target,
    testTag = "shelf-cloud-tab-$key",
    title = cloudTileTitle(mapping),
    subtitle = stringResource(R.string.shelf_cloud_subtitle),
    selected = false,
    highlighted = hovered,
    compact = compact,
    onClick = { ui.openCloud(mapping) },
    onLongClickLabel = stringResource(R.string.shelf_cloud_edit_cover),
    onLongClick = {
      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
      ui.editCloudCover(mapping)
    },
    cover = { tileModifier -> CloudCoverImage(ui.cloudCoverFile(key), tileModifier) },
  )
}

/**
 * The shell every tile of the row shares, so a cloud directory and a folder
 * line up and read as the same kind of entry.
 */
// The cover slot is only ever composed by one of the two mutually exclusive
// layouts below, so reusing it cannot carry slot state across a branch switch.
@Suppress("ktlint:compose:content-slot-reused")
@Composable
private fun ShelfTabTile(
  drag: ShelfFolderDragState,
  target: ShelfFolderDragState.Target,
  testTag: String,
  title: String,
  subtitle: String,
  selected: Boolean,
  highlighted: Boolean,
  compact: Boolean,
  onClick: () -> Unit,
  onLongClickLabel: String?,
  onLongClick: (() -> Unit)?,
  cover: @Composable (Modifier) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scale by animateFloatAsState(if (highlighted && target.acceptsBooks) 1.06f else 1f, label = "shelf-tab-scale")
  val colors = MaterialTheme.colorScheme
  val shape = MaterialTheme.shapes.large
  // A tile that cannot take the book is tinted as a refusal, so the gesture
  // reads "not here" before the finger is lifted.
  val refusing = highlighted && !target.acceptsBooks
  val container by animateColorAsState(
    targetValue = when {
      refusing -> colors.errorContainer
      highlighted -> colors.primaryContainer
      else -> colors.surfaceContainerLow
    },
    label = "shelf-tab-container",
  )
  val titleColor = when {
    refusing -> colors.onErrorContainer
    highlighted -> colors.onPrimaryContainer
    else -> colors.onSurface
  }
  val countColor = when {
    refusing -> colors.onErrorContainer.copy(alpha = 0.8f)
    highlighted -> colors.onPrimaryContainer.copy(alpha = 0.8f)
    else -> colors.onSurfaceVariant
  }
  val outline = if (refusing) colors.error.copy(alpha = 0.6f) else colors.primary.copy(alpha = 0.6f)
  Box(
    modifier = modifier
      .shelfDropTarget(drag, target)
      .testTag(testTag)
      .semantics {
        // Only the open folder is selected; a tile the finger drags over is
        // merely highlighted, and a screen reader must not call that selected.
        this.selected = selected
        role = Role.Tab
      }
      .graphicsLayer {
        scaleX = scale
        scaleY = scale
      }
      .clip(shape)
      .background(container)
      .then(if (highlighted) Modifier.border(2.dp, outline, shape) else Modifier)
      .combinedClickable(
        onClick = onClick,
        onLongClickLabel = onLongClickLabel,
        onLongClick = onLongClick,
      )
      .width(folderTileWidth(compact))
      .padding(if (compact) 8.dp else 6.dp),
  ) {
    if (compact) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        cover(Modifier.size(40.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
          Text(title, style = MaterialTheme.typography.titleSmall, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(
            subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = countColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    } else {
      Column {
        cover(Modifier.fillMaxWidth().aspectRatio(1.5f))
        Text(
          title,
          modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp),
          style = MaterialTheme.typography.titleSmall,
          color = titleColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          subtitle,
          modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 2.dp),
          style = MaterialTheme.typography.labelSmall,
          color = countColor,
        )
      }
    }
  }
}

/** A folder shows its cover, the main shelf a small stack of books. */
@Composable
private fun FolderTabCover(
  ui: ShelfCollectionsUi,
  folder: ShelfCollection?,
  modifier: Modifier = Modifier,
) {
  if (folder != null) {
    ShelfFolderCover(ui.coverFile(folder), modifier)
    return
  }
  val colors = MaterialTheme.colorScheme
  Box(
    modifier = modifier.clip(MaterialTheme.shapes.medium)
      .background(Brush.linearGradient(listOf(colors.primaryContainer, colors.secondaryContainer))),
  ) {
    Canvas(Modifier.fillMaxSize()) {
      val w = size.width
      val h = size.height
      val radius = CornerRadius(w * 0.06f)
      // three books lying on top of each other, the widest at the bottom
      drawRoundRect(colors.primary.copy(alpha = 0.85f), Offset(w * 0.13f, h * 0.63f), Size(w * 0.74f, h * 0.17f), radius)
      drawRoundRect(colors.primary.copy(alpha = 0.6f), Offset(w * 0.22f, h * 0.44f), Size(w * 0.56f, h * 0.17f), radius)
      drawRoundRect(colors.primary.copy(alpha = 0.38f), Offset(w * 0.17f, h * 0.25f), Size(w * 0.66f, h * 0.17f), radius)
      // the bookmark ribbon of the top one
      drawRoundRect(
        colors.onPrimaryContainer.copy(alpha = 0.85f),
        Offset(w * 0.63f, h * 0.2f),
        Size(w * 0.11f, h * 0.26f),
        radius,
      )
    }
  }
}

/**
 * The cover of a cloud directory: the picked picture, or the drive icon when
 * there is none. The tile and its editor share it, so the preview and the tile
 * can never disagree.
 *
 * The fallback is drawn from fixed blues rather than the scheme's tertiary
 * container: an expressive scheme tints tertiary green, which reads as "empty
 * folder" next to the blue folder tiles next to it, and a streamed directory is
 * not a folder.
 */
@Composable
internal fun CloudCoverImage(
  data: Any?,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier.clip(MaterialTheme.shapes.medium)
      .background(
        Brush.linearGradient(
          colorStops = CloudCoverStops,
          start = Offset.Zero,
          end = Offset.Infinite,
        ),
      ),
    contentAlignment = Alignment.Center,
  ) {
    if (data != null) {
      AsyncImage(model = data, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else {
      Icon(
        VoiceIcons.CloudDrive,
        contentDescription = null,
        modifier = Modifier.fillMaxSize(0.56f),
        tint = CloudCoverIcon,
      )
    }
  }
}

// Fixed blues for the cloud directory cover: the same family the streamed
// player cover uses, so a directory and a book from it read as one source.
// The backdrop runs diagonally into a warm red corner instead of staying a flat
// navy - a single flat tone read as a disabled tile next to the blue folders.
private val CloudCoverStops = arrayOf(
  0f to Color(0xFF3B5E92),
  0.42f to Color(0xFF2A4A78),
  0.72f to Color(0xFF6E3F4E),
  1f to Color(0xFFA85B4E),
)
private val CloudCoverIcon = Color(0xFFD3E0F4)

@Composable
private fun FolderMenuItem(
  label: Int,
  icon: ImageVector,
  destructive: Boolean = false,
  enabled: Boolean = true,
  onClick: () -> Unit,
) {
  val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
  DropdownMenuItem(
    text = { Text(stringResource(label), color = color) },
    leadingIcon = { Icon(icon, null, tint = color) },
    enabled = enabled,
    onClick = onClick,
  )
}

@Composable
internal fun ShelfFolderCover(
  data: Any?,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  Box(
    modifier = modifier.clip(MaterialTheme.shapes.medium)
      .background(Brush.linearGradient(listOf(colors.primaryContainer, colors.secondaryContainer))),
    contentAlignment = Alignment.Center,
  ) {
    if (data != null) {
      // The placeholder art would be drawn under the picture and never seen.
      AsyncImage(model = data, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else {
      Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val radius = CornerRadius(w * 0.055f)
        drawCircle(colors.primary.copy(alpha = 0.07f), w * 0.47f, Offset(w * 0.95f, h * 0.08f))
        drawRoundRect(colors.primary.copy(alpha = 0.12f), Offset(w * 0.2f, h * 0.24f), Size(w * 0.3f, h * 0.28f), radius)
        drawRoundRect(colors.primary.copy(alpha = 0.14f), Offset(w * 0.2f, h * 0.33f), Size(w * 0.6f, h * 0.44f), radius)
        drawRoundRect(colors.surface.copy(alpha = 0.64f), Offset(w * 0.27f, h * 0.36f), Size(w * 0.46f, h * 0.3f), radius)
        drawRoundRect(
          Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.8f), colors.tertiary.copy(alpha = 0.65f))),
          Offset(w * 0.2f, h * 0.45f),
          Size(w * 0.6f, h * 0.36f),
          radius,
        )
        drawRoundRect(Color.White.copy(alpha = 0.5f), Offset(w * 0.29f, h * 0.57f), Size(w * 0.14f, h * 0.035f), radius)
      }
    }
  }
}

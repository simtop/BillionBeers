package com.simtop.billionbeers.shared.savedfilters

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.simtop.billionbeers.domain.models.SavedFilterPreset
import com.simtop.billionbeers.shared.designsystem.components.SharedLazyColumn
import com.simtop.billionbeers.shared.designsystem.controls.BrandButton
import com.simtop.billionbeers.shared.designsystem.controls.BrandCircularProgressIndicator
import com.simtop.billionbeers.shared.designsystem.controls.BrandIcon
import com.simtop.billionbeers.shared.designsystem.controls.BrandIconButton
import com.simtop.billionbeers.shared.designsystem.controls.BrandOutlinedTextField
import com.simtop.billionbeers.shared.designsystem.controls.BrandText
import com.simtop.billionbeers.shared.designsystem.controls.DeleteIcon
import com.simtop.billionbeers.shared.designsystem.controls.FilterIcon
import com.simtop.billionbeers.shared.designsystem.controls.RenameIcon
import com.simtop.billionbeers.shared.designsystem.theme.BillionBeersTheme
import com.simtop.core.core.CommonUiState
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

internal expect val showFilterMenu: Boolean

data class SavedFiltersStrings(
  val empty: String,
  val loadFailed: String,
  val name: String,
  val rename: String,
  val delete: String,
)

@Composable
fun SharedSavedFiltersContent(
  viewState: CommonUiState<List<SavedFilterPreset>>,
  strings: SavedFiltersStrings,
  onApply: (SavedFilterPreset) -> Unit,
  onRename: suspend (SavedFilterPreset, String) -> Boolean,
  onDelete: suspend (SavedFilterPreset) -> Boolean,
  modifier: Modifier = Modifier,
) {
  when (val state = viewState) {
    CommonUiState.Loading ->
      Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        BrandCircularProgressIndicator()
      }
    CommonUiState.Empty ->
      SavedFiltersList(emptyList(), strings, onApply, onRename, onDelete, modifier)
    is CommonUiState.Error ->
      Box(
        modifier.fillMaxSize().testTag("saved_filters_load_error"),
        contentAlignment = Alignment.Center,
      ) {
        BrandText(strings.loadFailed)
      }
    is CommonUiState.Success ->
      SavedFiltersList(state.data, strings, onApply, onRename, onDelete, modifier)
  }
}

@Composable
private fun SavedFiltersList(
  presets: List<SavedFilterPreset>,
  strings: SavedFiltersStrings,
  onApply: (SavedFilterPreset) -> Unit,
  onRename: suspend (SavedFilterPreset, String) -> Boolean,
  onDelete: suspend (SavedFilterPreset) -> Boolean,
  modifier: Modifier,
) {
  SharedLazyColumn(modifier.padding(horizontal = 8.dp, vertical = 12.dp)) {
    if (presets.isEmpty()) item { BrandText(strings.empty) }
    items(presets, key = SavedFilterPreset::id) { preset ->
      SavedFilterRow(preset, strings, onApply, onRename, onDelete)
    }
  }
}

@Composable
private fun SavedFilterRow(
  preset: SavedFilterPreset,
  strings: SavedFiltersStrings,
  onApply: (SavedFilterPreset) -> Unit,
  onRename: suspend (SavedFilterPreset, String) -> Boolean,
  onDelete: suspend (SavedFilterPreset) -> Boolean,
) {
  var editing by rememberSaveable(preset.id) { mutableStateOf(false) }
  var name by rememberSaveable(preset.id, preset.name) { mutableStateOf(preset.name) }
  var renaming by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  Column(
    modifier =
      Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("saved-filter-${preset.id}"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    if (editing) {
      BrandOutlinedTextField(
        value = name,
        onValueChange = { value ->
          if (renaming) return@BrandOutlinedTextField
          if (value.length <= SavedFilterPreset.MAX_NAME_LENGTH) name = value
        },
        label = { BrandText(strings.name) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        enabled = !renaming,
      )
      BrandButton(
        onClick = {
          if (!renaming) {
            renaming = true
            scope.launch {
              try {
                if (onRename(preset, name)) editing = false
              } finally {
                renaming = false
              }
            }
          }
        },
        enabled = !renaming,
      ) {
        BrandText(strings.rename)
      }
    } else {
      FilterActions(
        preset,
        strings,
        onApply,
        { editing = true },
        { scope.launch { onDelete(preset) } },
      )
    }
  }
}

@Composable
private fun FilterActions(
  preset: SavedFilterPreset,
  strings: SavedFiltersStrings,
  onApply: (SavedFilterPreset) -> Unit,
  onRename: () -> Unit,
  onDelete: () -> Unit,
) {
  BoxWithConstraints(
    Modifier.fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(BillionBeersTheme.colorScheme.surfaceContainerLow)
  ) {
    val width = minOf(80.dp * LocalDensity.current.fontScale, (maxWidth - 16.dp) / 2)
    val travel = with(LocalDensity.current) { (width * 2 + 16.dp).toPx() }
    val swipe =
      remember(travel) {
        AnchoredDraggableState(
          false,
          DraggableAnchors {
            false at 0f
            true at -travel
          },
        )
      }
    val visible = swipe.requireOffset() < 0f
    Box(
      Modifier.fillMaxWidth().anchoredDraggable(swipe, Orientation.Horizontal),
      contentAlignment = Alignment.CenterStart,
    ) {
      FilterSummary(preset, strings, swipe, onApply)
      Row(
        Modifier.align(Alignment.CenterEnd)
          .offset { IntOffset((travel + swipe.requireOffset()).roundToInt(), 0) }
          .then(if (visible) Modifier else Modifier.clearAndSetSemantics {})
          .padding(8.dp)
      ) {
        val action = Modifier.width(width)
        FilterAction(
          strings.rename,
          RenameIcon,
          action.clickable(enabled = visible, role = Role.Button, onClick = onRename),
        )
        FilterAction(
          strings.delete,
          DeleteIcon,
          action.clickable(enabled = visible, role = Role.Button, onClick = onDelete),
          destructive = true,
        )
      }
    }
  }
}

@Composable
private fun FilterSummary(
  preset: SavedFilterPreset,
  strings: SavedFiltersStrings,
  swipe: AnchoredDraggableState<Boolean>,
  onApply: (SavedFilterPreset) -> Unit,
) {
  val scope = rememberCoroutineScope()
  val visible = swipe.requireOffset() < 0f
  val actions = "${strings.rename}, ${strings.delete}"
  val colors = BillionBeersTheme.colorScheme
  val inset = 12.dp
  val iconSize = 44.dp
  // Slide the leading icon away, keeping the name in view as the actions enter.
  val shift = with(LocalDensity.current) { (iconSize + inset).roundToPx() }
  Row(
    Modifier.fillMaxWidth()
      .drawWithContent {
        val covered = -swipe.requireOffset()
        val rtl = layoutDirection == LayoutDirection.Rtl
        clipRect(
          left = if (rtl) covered else 0f,
          right = if (rtl) size.width else size.width - covered,
        ) {
          this@drawWithContent.drawContent()
        }
      }
      .offset { IntOffset(swipe.requireOffset().roundToInt().coerceAtLeast(-shift), 0) },
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      Modifier.weight(1f)
        .combinedClickable(
          role = Role.Button,
          onLongClickLabel = actions,
          onLongClick = { scope.launch { swipe.animateTo(!swipe.targetValue) } },
          onClick = {
            if (visible) scope.launch { swipe.animateTo(false) } else onApply(preset)
          },
        )
        .heightIn(min = 72.dp)
        .padding(horizontal = inset, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(inset),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      BrandIcon(
        FilterIcon,
        null,
        modifier =
          Modifier.size(iconSize)
            .background(
              colors.primaryContainer,
              RoundedCornerShape(12.dp),
            )
            .padding(10.dp),
        tint = colors.onPrimaryContainer,
      )
      Column {
        BrandText(
          preset.name,
          style = BillionBeersTheme.typography.titleMedium,
          color = colors.onSurface,
        )
        val term = preset.query.search
        if (!term.isNullOrBlank() && !term.equals(preset.name, ignoreCase = true)) {
          BrandText(
            term,
            style = BillionBeersTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
    if (showFilterMenu && visible) {
      Spacer(Modifier.width(48.dp))
    } else if (showFilterMenu) {
      BrandIconButton(
        onClick = { scope.launch { swipe.animateTo(true) } },
        modifier = Modifier.semantics { contentDescription = actions },
      ) {
        BrandText("⋯")
      }
    }
  }
}

@Composable
private fun FilterAction(
  label: String,
  icon: ImageVector,
  modifier: Modifier,
  destructive: Boolean = false,
) {
  val colors = BillionBeersTheme.colorScheme
  Column(
    modifier,
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Box(
      Modifier.size(64.dp, 44.dp)
        .background(
          if (destructive) colors.error else colors.primary,
          CircleShape,
        ),
      contentAlignment = Alignment.Center,
    ) {
      BrandIcon(icon, null, tint = if (destructive) colors.onError else colors.onPrimary)
    }
    BrandText(label, style = BillionBeersTheme.typography.labelMedium, textAlign = TextAlign.Center)
  }
}

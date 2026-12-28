package com.simtop.billionbeers.shared.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.shared.designsystem.controls.BrandAvailabilityBadge
import com.simtop.billionbeers.shared.designsystem.controls.BrandCard
import com.simtop.billionbeers.shared.designsystem.controls.BrandText
import com.simtop.billionbeers.shared.designsystem.theme.BillionBeersTheme

/** Hosts supply localized/formatted copy and their image loader; layout is shared. */
@Immutable data class BeerListItemLabels(val abv: String, val ibu: String, val availability: String)

/**
 * Shared beer row: one button with merged beer text and availability state. Metrics/status wrap;
 * title and tagline default to two lines each. Hosts can show longer copy and optional
 * style/brewery text. Full text stays in semantics and the row opens detail. Hosts supply localized
 * labels and an image slot that honors its modifier. The rounded portrait tile owns geometry;
 * loading, failure and decoding stay in the host.
 */
@Composable
// The host image slot and title policy are explicit parts of this UI boundary.
@Suppress("LongParameterList")
fun SharedBeerListItem(
  beer: Beer,
  labels: BeerListItemLabels,
  onClick: () -> Unit,
  imageContent: @Composable (Modifier) -> Unit,
  modifier: Modifier = Modifier,
  titleMaxLines: Int = 2,
  taglineMaxLines: Int = 2,
  classification: String = "",
) {
  BrandCard(
    onClick = onClick,
    modifier =
      modifier
        .fillMaxWidth()
        .padding(
          horizontal = BillionBeersTheme.spacing.medium,
          vertical = BillionBeersTheme.spacing.small,
        )
        .testTag("beer_list_item")
        .minimumInteractiveComponentSize()
        .semantics {
          stateDescription = labels.availability
        },
    containerColor = BillionBeersTheme.colorScheme.surface,
  ) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .padding(BillionBeersTheme.spacing.small + BillionBeersTheme.spacing.extraSmall),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier =
          // The row already names the beer. Host artwork must never add a second label.
          Modifier.clearAndSetSemantics {}
            .width(BillionBeersTheme.brand.beerArtworkSize.width)
            .height(BillionBeersTheme.brand.beerArtworkSize.height)
            .clip(
              RoundedCornerShape(
                BillionBeersTheme.spacing.small + BillionBeersTheme.spacing.extraSmall
              )
            )
      ) {
        imageContent(Modifier.matchParentSize())
      }

      Spacer(modifier = Modifier.width(BillionBeersTheme.spacing.medium))

      // Beer Details
      Column(modifier = Modifier.weight(1f)) {
        BrandText(
          text = beer.name,
          style = BillionBeersTheme.brand.beerTitle,
          maxLines = titleMaxLines,
          overflow = TextOverflow.Ellipsis,
        )

        if (beer.tagline.isNotBlank()) {
          Spacer(modifier = Modifier.height(BillionBeersTheme.spacing.extraSmall))
          BrandText(
            text = beer.tagline,
            style = BillionBeersTheme.typography.bodyMedium,
            color = BillionBeersTheme.colorScheme.onSurfaceVariant,
            maxLines = taglineMaxLines,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (classification.isNotBlank()) {
          Spacer(modifier = Modifier.height(BillionBeersTheme.spacing.extraSmall))
          BrandText(
            text = classification,
            style = BillionBeersTheme.typography.labelMedium,
            color = BillionBeersTheme.colorScheme.onSurfaceVariant,
          )
        }

        Spacer(modifier = Modifier.height(BillionBeersTheme.spacing.small))

        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(BillionBeersTheme.spacing.small),
          verticalArrangement = Arrangement.spacedBy(BillionBeersTheme.spacing.small),
        ) {
          BrandText(
            text = labels.abv + "  ·  " + labels.ibu,
            style = BillionBeersTheme.typography.labelMedium,
            color = BillionBeersTheme.colorScheme.onSurfaceVariant,
          )
          // The button already reports this badge as its state.
          BrandAvailabilityBadge(
            text = labels.availability,
            available = beer.availability,
            modifier = Modifier.clearAndSetSemantics {},
          )
        }
      }
    }
  }
}

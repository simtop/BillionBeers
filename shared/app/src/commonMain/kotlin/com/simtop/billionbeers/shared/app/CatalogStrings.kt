package com.simtop.billionbeers.shared.app

import androidx.compose.runtime.Composable
import billionbeers.shared.app.generated.resources.Res
import billionbeers.shared.app.generated.resources.abv
import billionbeers.shared.app.generated.resources.add_to_favorites
import billionbeers.shared.app.generated.resources.all_styles
import billionbeers.shared.app.generated.resources.available
import billionbeers.shared.app.generated.resources.back
import billionbeers.shared.app.generated.resources.beer_count
import billionbeers.shared.app.generated.resources.breweries_tab
import billionbeers.shared.app.generated.resources.brewery_founded
import billionbeers.shared.app.generated.resources.browse
import billionbeers.shared.app.generated.resources.browse_empty
import billionbeers.shared.app.generated.resources.catalog
import billionbeers.shared.app.generated.resources.clear_filters
import billionbeers.shared.app.generated.resources.clear_style
import billionbeers.shared.app.generated.resources.delete
import billionbeers.shared.app.generated.resources.description
import billionbeers.shared.app.generated.resources.details
import billionbeers.shared.app.generated.resources.end_list
import billionbeers.shared.app.generated.resources.end_results
import billionbeers.shared.app.generated.resources.favorites
import billionbeers.shared.app.generated.resources.favorites_empty
import billionbeers.shared.app.generated.resources.fermentation
import billionbeers.shared.app.generated.resources.filter_name
import billionbeers.shared.app.generated.resources.filter_preset_limit_reached
import billionbeers.shared.app.generated.resources.filters_empty
import billionbeers.shared.app.generated.resources.food_pairing
import billionbeers.shared.app.generated.resources.ibu
import billionbeers.shared.app.generated.resources.image_description
import billionbeers.shared.app.generated.resources.ingredients
import billionbeers.shared.app.generated.resources.load_error
import billionbeers.shared.app.generated.resources.load_failed
import billionbeers.shared.app.generated.resources.load_more_failed
import billionbeers.shared.app.generated.resources.mark_as_empty
import billionbeers.shared.app.generated.resources.mutate_filter_failed
import billionbeers.shared.app.generated.resources.no_beers
import billionbeers.shared.app.generated.resources.no_image
import billionbeers.shared.app.generated.resources.no_results
import billionbeers.shared.app.generated.resources.out_of_stock
import billionbeers.shared.app.generated.resources.recommended_glasses
import billionbeers.shared.app.generated.resources.refill_barrels
import billionbeers.shared.app.generated.resources.released
import billionbeers.shared.app.generated.resources.remove_from_favorites
import billionbeers.shared.app.generated.resources.rename
import billionbeers.shared.app.generated.resources.result_count
import billionbeers.shared.app.generated.resources.retry
import billionbeers.shared.app.generated.resources.save_filter
import billionbeers.shared.app.generated.resources.save_filter_failed
import billionbeers.shared.app.generated.resources.saved_filters
import billionbeers.shared.app.generated.resources.search
import billionbeers.shared.app.generated.resources.search_hint
import billionbeers.shared.app.generated.resources.search_prompt
import billionbeers.shared.app.generated.resources.serving_temperature
import billionbeers.shared.app.generated.resources.srm
import billionbeers.shared.app.generated.resources.starting
import billionbeers.shared.app.generated.resources.style_filter
import com.simtop.billionbeers.shared.beerbrowse.BrowseStrings
import com.simtop.billionbeers.shared.beerdetail.BeerDetailStrings
import com.simtop.billionbeers.shared.beerdetail.formatServingTemperatureRange
import com.simtop.billionbeers.shared.presentation.BeerListItemLabels
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

// Desktop and Web follow the Compose resource environment. Native hosts can still
// supply their own SharedAppStrings and platform-specific number formatting.
@Composable
fun catalogStrings(metricValue: (Double) -> String): SharedAppStrings =
  SharedAppStrings(
    chrome =
      SharedAppChromeStrings(
        appTitle = "Billion Beers",
        back = stringResource(Res.string.back),
        list = stringResource(Res.string.catalog),
        favorites = stringResource(Res.string.favorites),
        search = stringResource(Res.string.search),
        browse = stringResource(Res.string.browse),
        savedFilters = stringResource(Res.string.saved_filters),
        error = stringResource(Res.string.load_error),
      ),
    list =
      SharedAppListStrings(
        loadMoreFailed = stringResource(Res.string.load_more_failed),
        retry = stringResource(Res.string.retry),
        endOfList = { pluralStringResource(Res.plurals.end_list, it, it) },
      ),
    favorites =
      SharedAppFavoritesStrings(
        empty = stringResource(Res.string.favorites_empty),
        error = stringResource(Res.string.load_error),
      ),
    search =
      SharedAppSearchStrings(
        hint = stringResource(Res.string.search_hint),
        styleFilter = stringResource(Res.string.style_filter),
        allStyles = stringResource(Res.string.all_styles),
        clearStyle = stringResource(Res.string.clear_style),
        clearFilters = stringResource(Res.string.clear_filters),
        prompt = stringResource(Res.string.search_prompt),
        noResults = { stringResource(Res.string.no_results, it) },
        resultCount = { pluralStringResource(Res.plurals.result_count, it, it) },
        loadMoreFailed = stringResource(Res.string.load_more_failed),
        retry = stringResource(Res.string.retry),
        endOfList = { pluralStringResource(Res.plurals.end_results, it, it) },
      ),
    savedFilters =
      SharedAppSavedFiltersStrings(
        empty = stringResource(Res.string.filters_empty),
        loadFailed = stringResource(Res.string.load_failed),
        name = stringResource(Res.string.filter_name),
        rename = stringResource(Res.string.rename),
        delete = stringResource(Res.string.delete),
      ),
    savedFilterActions =
      SharedAppSavedFilterActionStrings(
        saveFilter = stringResource(Res.string.save_filter),
        filterPresetLimitReached = stringResource(Res.string.filter_preset_limit_reached),
        saveFilterFailed = stringResource(Res.string.save_filter_failed),
        mutateFilterFailed = stringResource(Res.string.mutate_filter_failed),
      ),
    browseStrings =
      BrowseStrings(
        back = stringResource(Res.string.back),
        title = stringResource(Res.string.browse),
        stylesTab = stringResource(Res.string.style_filter),
        breweriesTab = stringResource(Res.string.breweries_tab),
        emptyState = stringResource(Res.string.browse_empty),
        noBeers = stringResource(Res.string.no_beers),
        retry = stringResource(Res.string.retry),
        loadMoreFailed = stringResource(Res.string.load_more_failed),
        breweryFounded = { country, year ->
          stringResource(Res.string.brewery_founded, country, year)
        },
        beersCount = { pluralStringResource(Res.plurals.beer_count, it, it) },
        endOfList = { pluralStringResource(Res.plurals.end_list, it, it) },
      ),
    detailStrings =
      BeerDetailStrings(
        back = stringResource(Res.string.back),
        imageDescription = { beerImageDescription(it) },
        addToFavorites = stringResource(Res.string.add_to_favorites),
        removeFromFavorites = stringResource(Res.string.remove_from_favorites),
        available = stringResource(Res.string.available),
        outOfStock = stringResource(Res.string.out_of_stock),
        markAsEmpty = stringResource(Res.string.mark_as_empty),
        refillBarrels = stringResource(Res.string.refill_barrels),
        styleAndBrewery = { style, brewery -> "$style · $brewery" },
        description = stringResource(Res.string.description),
        foodPairing = stringResource(Res.string.food_pairing),
        abv = stringResource(Res.string.abv),
        ibu = stringResource(Res.string.ibu),
        details = stringResource(Res.string.details),
        srm = stringResource(Res.string.srm),
        released = stringResource(Res.string.released),
        servingTemperature = stringResource(Res.string.serving_temperature),
        servingTemperatureValue = { minTemperature, maxTemperature ->
          formatServingTemperatureRange(minTemperature, maxTemperature)
        },
        metricValue = metricValue,
        fermentation = stringResource(Res.string.fermentation),
        ingredients = stringResource(Res.string.ingredients),
        recommendedGlasses = stringResource(Res.string.recommended_glasses),
      ),
  )

@Composable
fun beerImageDescription(name: String): String = stringResource(Res.string.image_description, name)

@Composable
fun catalogRowLabels(abv: String, ibu: String, available: Boolean) =
  BeerListItemLabels(
    abv = "${stringResource(Res.string.abv)}: $abv%",
    ibu = "${stringResource(Res.string.ibu)}: $ibu",
    availability = availabilityText(available),
  )

@Composable
private fun availabilityText(available: Boolean): String =
  stringResource(if (available) Res.string.available else Res.string.out_of_stock)

@Composable fun retryText(): String = stringResource(Res.string.retry)

@Composable fun loadErrorText(): String = stringResource(Res.string.load_error)

@Composable fun missingImageText(): String = stringResource(Res.string.no_image)

@Composable fun startingText(): String = stringResource(Res.string.starting)

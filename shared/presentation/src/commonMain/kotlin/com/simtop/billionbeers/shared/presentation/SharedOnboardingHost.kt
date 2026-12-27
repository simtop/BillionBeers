package com.simtop.billionbeers.shared.presentation

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import billionbeers.shared.presentation.generated.resources.Res
import billionbeers.shared.presentation.generated.resources.welcome_back
import billionbeers.shared.presentation.generated.resources.welcome_body
import billionbeers.shared.presentation.generated.resources.welcome_collection_body
import billionbeers.shared.presentation.generated.resources.welcome_collection_headline
import billionbeers.shared.presentation.generated.resources.welcome_explore
import billionbeers.shared.presentation.generated.resources.welcome_favorite_hint
import billionbeers.shared.presentation.generated.resources.welcome_got_it
import billionbeers.shared.presentation.generated.resources.welcome_headline
import billionbeers.shared.presentation.generated.resources.welcome_next
import billionbeers.shared.presentation.generated.resources.welcome_page_position
import billionbeers.shared.presentation.generated.resources.welcome_reassurance
import billionbeers.shared.presentation.generated.resources.welcome_skip
import com.simtop.billionbeers.shared.designsystem.controls.BrandCollectionIllustration
import com.simtop.billionbeers.shared.designsystem.controls.BrandSurface
import com.simtop.billionbeers.shared.designsystem.controls.BrandWelcomeIllustration
import com.simtop.billionbeers.shared.designsystem.theme.BillionBeersTheme
import org.jetbrains.compose.resources.stringResource

private const val ONBOARDING_TRANSITION_MILLIS = 200

private enum class OnboardingDestination {
  RESOLVING,
  WELCOME,
  APP,
}

/** Waits for stored completion before exposing either welcome or contextual hints. */
@Composable
fun SharedOnboardingHost(
  controller: OnboardingController,
  bypassWelcome: Boolean = false,
  modifier: Modifier = Modifier,
  welcome: @Composable (() -> Unit) -> Unit,
  content: @Composable () -> Unit,
) {
  val state by controller.state.collectAsState()
  val destination =
    when {
      bypassWelcome -> OnboardingDestination.APP
      state == null -> OnboardingDestination.RESOLVING
      state?.isComplete(OnboardingIntroductions.welcome) == true -> OnboardingDestination.APP
      else -> OnboardingDestination.WELCOME
    }
  Crossfade(
    targetState = destination,
    modifier = modifier,
    animationSpec = tween(ONBOARDING_TRANSITION_MILLIS),
    label = "Onboarding destination",
  ) { current ->
    when (current) {
      OnboardingDestination.APP -> {
        CompositionLocalProvider(
          LocalOnboardingHints provides controller.takeUnless { bypassWelcome || state == null }
        ) {
          content()
        }
      }
      OnboardingDestination.RESOLVING ->
        BrandSurface(Modifier.fillMaxSize(), color = BillionBeersTheme.colorScheme.background) {}
      OnboardingDestination.WELCOME ->
        welcome { controller.complete(OnboardingIntroductions.welcome) }
    }
  }
}

@Composable
fun SharedWelcomeScreen(
  onComplete: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val pages =
    listOf(
      SharedIntroductionPage(
        IntroductionStrings(
          "Billion Beers",
          stringResource(Res.string.welcome_headline),
          stringResource(Res.string.welcome_body),
          stringResource(Res.string.welcome_next),
          stringResource(Res.string.welcome_reassurance),
        ),
        illustration = { BrandWelcomeIllustration(it) },
      ),
      SharedIntroductionPage(
        IntroductionStrings(
          "Billion Beers",
          stringResource(Res.string.welcome_collection_headline),
          stringResource(Res.string.welcome_collection_body),
          stringResource(Res.string.welcome_explore),
          stringResource(Res.string.welcome_reassurance),
        ),
        illustration = { BrandCollectionIllustration(it) },
      ),
    )
  val descriptions =
    pages.indices.map { stringResource(Res.string.welcome_page_position, it + 1, pages.size) }
  SharedIntroductionFlow(
    pages = pages,
    pagerState = rememberPagerState(pageCount = { pages.size }),
    backLabel = stringResource(Res.string.welcome_back),
    skipLabel = stringResource(Res.string.welcome_skip),
    pageDescription = { descriptions[it] },
    onComplete = onComplete,
    modifier = modifier,
  )
}

@Composable fun favoriteHintText(): String = stringResource(Res.string.welcome_favorite_hint)

@Composable fun dismissHintText(): String = stringResource(Res.string.welcome_got_it)

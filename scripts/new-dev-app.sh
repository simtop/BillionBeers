#!/bin/bash
set -euo pipefail

# Run from the repository root. Gradle discovers modules by their build scripts.
export LC_ALL=C
fail() { echo "error: $*" >&2; exit 1; }

FEATURE="${1:-}"
[[ $FEATURE =~ ^[a-z][a-z0-9]*$ ]] || fail "expected a lowercase feature suffix, e.g. favorites"
DEFAULT_PASCAL="$(tr '[:lower:]' '[:upper:]' <<< "${FEATURE:0:1}")${FEATURE:1}"
PASCAL="${2:-$DEFAULT_PASCAL}"
GRADLE_PATH="${3:-:feature:$FEATURE}"

MODULE_DIR="app-dev-$FEATURE"
PACKAGE="com.simtop.billionbeers.dev$FEATURE"
PACKAGE_PATH="com/simtop/billionbeers/dev$FEATURE"
APP_CLASS="Dev${PASCAL}Application"

[[ $PASCAL =~ ^[A-Z][A-Za-z0-9]*$ ]] || fail "expected a PascalCase class prefix"
[[ $GRADLE_PATH =~ ^(:[a-z][a-z0-9]*(-[a-z0-9]+)*)+$ ]] || fail "invalid Gradle path"
[[ ! -e $MODULE_DIR && ! -L $MODULE_DIR ]] || fail "$MODULE_DIR already exists"

MODULE_PATH=${GRADLE_PATH#:}
BUILD_FILE="${MODULE_PATH//://}/build.gradle.kts"
[[ -f $BUILD_FILE ]] || fail "missing module build script: $BUILD_FILE"
if grep -Eq 'dynamic[.-]feature' "$BUILD_FILE"; then
  fail "$GRADLE_PATH is a dynamic feature. Use make install for the base app (ADR 0004)."
fi
grep -Eq 'id\("billionbeers\.android\.feature"\)' "$BUILD_FILE" ||
  fail "$GRADLE_PATH must be a regular Android feature"

case "$GRADLE_PATH" in
  :feature:favorites)
    SCREEN_IMPORT="import com.simtop.feature.favorites.FavoritesScreen"
    SCREEN="FavoritesScreen(onBeerClick = {})"
    ;;
  *)
    SCREEN_IMPORT=""
    SCREEN="// TODO: host the real $PASCAL screen here."
    ;;
esac

SRC_DIR="$MODULE_DIR/src/main/java/$PACKAGE_PATH"
DI_DIR="$SRC_DIR/di"
mkdir "$MODULE_DIR"
mkdir -p "$DI_DIR"

cat > "$MODULE_DIR/build.gradle.kts" <<EOF
plugins {
  id("billionbeers.android.application")
  id("billionbeers.android.compose")
  id("billionbeers.android.metro")
}

android {
  namespace = "$PACKAGE"

  // A new host has no legacy findings to suppress.
  lint { baseline = null }

  defaultConfig {
    applicationId = "$PACKAGE"
    versionCode = 1
    versionName = "1.0"
  }
}

dependencies {
  implementation(this.project("$GRADLE_PATH"))
  implementation(this.project(":beer-domain:api"))
  implementation(this.project(":beer-domain:fakes"))
  implementation(this.project(":core"))
  implementation(this.project(":core:designsystem"))
  implementation(libs.androidxActivityCompose)
}
EOF

cat > "$MODULE_DIR/src/main/AndroidManifest.xml" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <application
        android:name=".${APP_CLASS}"
        android:allowBackup="false"
        android:label="Dev: $PASCAL"
        android:supportsRtl="true"
        android:theme="@style/AppTheme">
        <activity
            android:name=".MainActivity"
            android:theme="@style/AppTheme.NoActionBar"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />

                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>

</manifest>
EOF

cat > "$SRC_DIR/${APP_CLASS}.kt" <<EOF
package $PACKAGE

import android.app.Application
import $PACKAGE.di.DevAppGraph
import com.simtop.core.di.GraphProvider
import dev.zacsweers.metro.createGraphFactory
import dev.zacsweers.metrox.viewmodel.MetroViewModelFactory

class $APP_CLASS : Application(), GraphProvider {
  lateinit var appGraph: DevAppGraph

  override val metroViewModelFactory: MetroViewModelFactory
    get() = appGraph.metroViewModelFactory

  override fun onCreate() {
    super.onCreate()
    appGraph = createGraphFactory<DevAppGraph.Factory>().create(this)
  }
}
EOF

cat > "$SRC_DIR/MainActivity.kt" <<EOF
package $PACKAGE

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import com.simtop.billionbeers.core.designsystem.theme.BillionBeersTheme
$SCREEN_IMPORT
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory

class MainActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val appGraph = (applicationContext as $APP_CLASS).appGraph
    enableEdgeToEdge()
    setContent {
      CompositionLocalProvider(LocalMetroViewModelFactory provides appGraph.metroViewModelFactory) {
        BillionBeersTheme {
          $SCREEN
        }
      }
    }
  }
}
EOF

cat > "$DI_DIR/DevAppGraph.kt" <<EOF
package $PACKAGE.di

import android.content.Context
import com.simtop.core.di.ApplicationContext
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.MetroViewModelFactory
import dev.zacsweers.metrox.viewmodel.MetroViewModelMultibindings

@DependencyGraph(AppScope::class)
interface DevAppGraph : MetroViewModelMultibindings {
  val metroViewModelFactory: MetroViewModelFactory

  @DependencyGraph.Factory
  fun interface Factory {
    fun create(@Provides @ApplicationContext context: Context): DevAppGraph
  }
}
EOF

# Every standalone app graph needs its own copy: Metro's multibinding maps don't cross
# application-module boundaries.
cat > "$DI_DIR/ViewModelMapsModule.kt" <<EOF
package $PACKAGE.di

import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import kotlin.reflect.KClass

@ContributesTo(AppScope::class)
interface ViewModelMapsModule {
  @Multibinds(allowEmpty = true) fun viewModels(): Map<KClass<out ViewModel>, ViewModel>

  @Multibinds(allowEmpty = true)
  fun assistedViewModels(): Map<KClass<out ViewModel>, ViewModelAssistedFactory>

  @Multibinds(allowEmpty = true)
  fun manualAssistedViewModels():
    Map<KClass<out ManualViewModelAssistedFactory>, ManualViewModelAssistedFactory>
}
EOF

if [[ $GRADLE_PATH == :feature:favorites ]]; then
  cat > "$DI_DIR/DevFakesModule.kt" <<EOF
package $PACKAGE.di

import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.billionbeers.testing.domain.FakeBeersRepository
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@ContributesTo(AppScope::class)
interface DevFakesModule {
  @Provides
  @SingleIn(AppScope::class)
  fun provideBeersRepository(): BeersRepository = FakeBeersRepository(initialBeers = favorites)
}

private val favorites =
  listOf(
    Beer(
      id = "1",
      name = "Harbor Pale",
      tagline = "Citrus and pine",
      description = "A crisp pale ale.",
      imageUrl = "",
      abv = 4.5,
      ibu = 35.0,
      foodPairing = listOf("Fish and chips"),
      isFavorite = true,
    ),
    Beer(
      id = "2",
      name = "Night Porter",
      tagline = "Roasted malt",
      description = "A dark porter with notes of cocoa.",
      imageUrl = "",
      abv = 5.2,
      ibu = 28.0,
      foodPairing = listOf("Chocolate cake"),
      isFavorite = true,
    ),
  )
EOF
  cat > "$MODULE_DIR/README.md" <<EOF
# Dev $PASCAL

Run \`make install MODULE=:$MODULE_DIR\` and open **Dev: $PASCAL**.
Favorites shows Harbor Pale and Night Porter offline. Taps stay on this screen.
Each new process starts with a fresh in-memory repository.

To see the empty state, change \`initialBeers = favorites\` to
\`initialBeers = emptyList()\` in \`di/DevFakesModule.kt\`, reinstall and reopen.
Restore the original argument and reinstall to bring back both rows.
EOF
  echo "Created $MODULE_DIR. Run make install MODULE=:$MODULE_DIR"
else
  cat > "$DI_DIR/DevFakesModule.kt" <<EOF
package $PACKAGE.di

// TODO: bind the repositories required by $PASCAL to AppScope fakes.
EOF
  cat > "$MODULE_DIR/README.md" <<EOF
# Dev $PASCAL (manual scaffold)

Bind the repositories for \`$GRADLE_PATH\` in \`di/DevFakesModule.kt\` and call the
feature screen in \`MainActivity.kt\`. Then run \`make install MODULE=:$MODULE_DIR\`.
EOF
  echo "Created manual scaffold $MODULE_DIR. Complete $DI_DIR/DevFakesModule.kt and $SRC_DIR/MainActivity.kt."
fi

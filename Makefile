# Variables
.DEFAULT_GOAL := help

MODULE ?=
REPO ?=
BRANCH ?=
SCENARIO ?= clean_build_warm
# Warm-ups matter here: at 1 warm-up every scenario was still descending (ADR 0011).
BUILD_BUDGET_WARMUPS ?= 6
BUILD_BUDGET_ITERATIONS ?= 10
NAME ?=
PASCAL ?=
FEATURE ?=
GRADLE_PATH ?=
LOCALE ?=

# Local resizable emulator defaults. Override one setting for a one-off run, or edit these values
# when changing the normal QA device. API 37 requires EMULATOR_IMAGE_TAG=google_apis_ps16k.
EMULATOR_AVD ?= BillionBeers_Resizable
EMULATOR_API ?= 35
EMULATOR_IMAGE_TAG ?= google_apis
EMULATOR_ABI ?= arm64-v8a
EMULATOR_DEVICE_PROFILE ?= resizable
EMULATOR_RAM_MB ?= 3072
EMULATOR_DATA_DISK ?= 8G
EMULATOR_CPU_CORES ?= 4
EMULATOR_LCD_WIDTH ?= 1080
EMULATOR_LCD_HEIGHT ?= 2400
EMULATOR_LCD_DENSITY ?= 420
EMULATOR_GPU_MODE ?= auto
CONFIRM ?= 0
ACCEPT_ANDROID_LICENSES ?= 0

EMULATOR_SCRIPT_ENV = \
	AVD_NAME="$(EMULATOR_AVD)" \
	ANDROID_API="$(EMULATOR_API)" \
	SYSTEM_IMAGE_TAG="$(EMULATOR_IMAGE_TAG)" \
	ABI="$(EMULATOR_ABI)" \
	DEVICE_PROFILE="$(EMULATOR_DEVICE_PROFILE)" \
	RAM_MB="$(EMULATOR_RAM_MB)" \
	DATA_DISK="$(EMULATOR_DATA_DISK)" \
	CPU_CORES="$(EMULATOR_CPU_CORES)" \
	LCD_WIDTH="$(EMULATOR_LCD_WIDTH)" \
	LCD_HEIGHT="$(EMULATOR_LCD_HEIGHT)" \
	LCD_DENSITY="$(EMULATOR_LCD_DENSITY)" \
	GPU_MODE="$(EMULATOR_GPU_MODE)" \
	CONFIRM="$(CONFIRM)" \
	ACCEPT_ANDROID_LICENSES="$(ACCEPT_ANDROID_LICENSES)"
EMULATOR_RUN = $(EMULATOR_SCRIPT_ENV) bash scripts/emulator.sh

MODULE_TRIMMED := $(strip $(MODULE))
MODULE_PREFIX = $(if $(MODULE_TRIMMED),$(MODULE_TRIMMED):,)
UNUSED_DEPS_MODULE = $(if $(MODULE_TRIMMED),$(MODULE_TRIMMED),:app)
SCREENSHOT_SCOPED = $(if $(MODULE_TRIMMED),--scoped,)
UI_TEST_MODULE = $(if $(MODULE_TRIMMED),$(MODULE_TRIMMED),:app)
UI_TEST_CLASS ?=
UI_TEST_CHECK_SCREEN_ROTATION ?= false
UI_TEST_RERUN ?= false
VERIFY_FAILURE_SCREENSHOT_ARTIFACT ?= false
# --rerun belongs after a direct AndroidTest task so Gradle does not invalidate its dependencies.
UI_TEST_RERUN_ARG = $(if $(filter true,$(UI_TEST_RERUN)),--rerun,)
UI_TEST_ARGS = $(if $(strip $(UI_TEST_CLASS)),-Pandroid.testInstrumentationRunnerArguments.class="$(strip $(UI_TEST_CLASS))",) $(if $(filter true,$(UI_TEST_CHECK_SCREEN_ROTATION)),-Pandroid.testInstrumentationRunnerArguments.UI_TEST_CHECK_SCREEN_ROTATION=true,) $(if $(filter true,$(VERIFY_FAILURE_SCREENSHOT_ARTIFACT)),-Pandroid.testInstrumentationRunnerArguments.VERIFY_FAILURE_SCREENSHOT_ARTIFACT=true,)

# One local output filter. Gateway sessions can export GRADLE_RUNNER=./gradlew.
GRADLE_RUNNER ?= $(shell if command -v rtk >/dev/null 2>&1; then echo "rtk gradlew"; else echo "./gradlew"; fi)
# -p build-logic does not load the root gradle.properties. Reuse its measured compiler heap
# instead of falling back to a 512 MB daemon when the convention sources need recompilation.
BUILD_LOGIC_KOTLIN_DAEMON_ARGS ?= $(shell sed -n 's/^kotlin.daemon.jvmargs=//p' gradle.properties)
IOS_HOST_DESTINATION ?= platform=iOS Simulator,name=iPhone 17 Pro,OS=26.4
IOS_SIMULATOR_CONFIDENCE_DIR ?= iosApp/build/ios-simulator-confidence
NODE_BIN_DIR ?= $(shell node_path="$$(command -v node 2>/dev/null || true)"; if [ -n "$$node_path" ]; then dirname "$$node_path"; else printf '%s' /opt/homebrew/bin; fi)
# The final distribution includes Compose resources; the intermediate Webpack output does not.
WEB_DISTRIBUTION_DIR ?= web-app/build/dist/wasmJs/productionExecutable
WEB_RELEASE_CONFIDENCE_DIR ?= web-app/build/web-release-confidence
DESKTOP_APP_DIR ?= desktop-app/build/compose/binaries/main/app/BillionBeers.app
DESKTOP_DMG_DIR ?= desktop-app/build/compose/binaries/main/dmg
SCREENSHOT_INVENTORY_DIR ?= build/reports/paparazzi/inventory
COMPOSE_PREVIEW_FQN ?= com.simtop.feature.favorites.FavoritesScreenKt.FavoritesEmptyPreview
COMPOSE_PREVIEW_OUTPUT ?= build/compose-previews
DESIGN_REVIEW_SCREEN ?= catalog
DESIGN_REVIEW_OUTPUT ?= design/reviews/$(DESIGN_REVIEW_SCREEN)/$(shell date -u +%Y%m%dT%H%M%SZ)/baseline
DESIGN_REVIEW_RUN ?= verify
.PHONY: detekt-baseline help setup setup-ai-tools update-android-skills build bundle-release prepare-release-version release-smoke install desktop-test desktop-run desktop-live desktop-package desktop-package-test desktop-package-smoke desktop-package-verify ios-simulator-evidence web-run web-image-proxy-test web-static-test web-verify ios-compile ios-framework ios-test ios-host-build ios-host-run ios-simulator-open ios-simulator-list ios-simulator-stop clean deep-clean test test-tier-inventory konsist check-data-layer-boundary architecture-policy compose-metrics ui-test ui-test-local ui-test-managed ui-test-managed-newest ui-test-managed-tablet ui-test-managed-ci ui-test-managed-all emulator-create emulator-recreate emulator-start emulator-stop emulator-status emulator-delete screenshot-record screenshot-verify screenshot-clean lint android-lint format check docs-check check-duplicates check-unused-deps dependency-guard dependency-guard-baseline check-gradle-compatibility-flags verification-metadata verification-metadata-reference verification-metadata-candidate health module-graph metro-graph architecture-report repo-doctor benchmark-micro benchmark-macro benchmark-check generate-baseline gradle-benchmark build-budget build-budget-check jacoco-report coverage-check update-docs install-profiler install-diffuse new-feature-module new-dev-app release-preflight play-listing-check play-listing-capture play-listing-reset store-frames

.PHONY: compose-preview screenshot-verify-run screenshot-inventory-record

define IOS_SIMULATOR_RESOLVE
	if [ -n "$${IOS_DEVICE_UDID:-}" ]; then device="$$IOS_DEVICE_UDID"; else \
		matches="$$(xcrun simctl list devices available | awk -F '[()]' -v destination='$(IOS_HOST_DESTINATION)' 'BEGIN { n=split(destination, parts, ","); for (i=1; i<=n; i++) { if (index(parts[i], "name=")==1) name=substr(parts[i], 6); if (index(parts[i], "OS=")==1) os=substr(parts[i], 4) } } /^-- / { runtime=""; if ($$2=="iOS") runtime=$$3; next } runtime==os && NF>=3 { device_name=$$1; sub(/ *$$/, "", device_name); sub(/^ */, "", device_name); if (device_name==name) print $$2 }')"; \
		count="$$(printf '%s\n' "$$matches" | awk 'NF { count++ } END { print count+0 }')"; \
		if [ "$$count" -eq 0 ]; then echo "No available simulator matches IOS_HOST_DESTINATION: $(IOS_HOST_DESTINATION)."; exit 1; fi; \
		if [ "$$count" -gt 1 ]; then echo "Multiple available simulators match IOS_HOST_DESTINATION: $(IOS_HOST_DESTINATION); set IOS_DEVICE_UDID."; exit 1; fi; \
		device="$$matches"; \
	fi
endef

##@ Getting started
help: ## Show commands grouped by purpose.
	@printf '\nBillionBeers commands\nUsage: make <target> [MODULE=:module] [SCENARIO=name]\n'
	@awk 'BEGIN {FS = ":.*## "} /^##@ / {printf "\n\033[1m%s\033[0m\n", substr($$0, 5); next} /^[a-zA-Z0-9_-]+:.*## / {printf "\033[36m%-40s\033[0m %s\n", $$1, $$2}' $(MAKEFILE_LIST)
	@printf '\nExamples:\n  make install\n  make test MODULE=:feature:beerslist\n  make ui-test-managed MODULE=:app\n  make ios-simulator-open\n  make gradle-benchmark SCENARIO=clean_build_warm\n'

.PHONY: make-help-test
make-help-test: ## Test grouped help, default invocation and documented action targets without Gradle.
	python3 scripts/test_make_help.py

setup: ## Setup local development environment (Git hooks, Git LFS, etc.).
	@echo "🔧 Setting up local development environment..."
	@if ! command -v git-lfs >/dev/null 2>&1; then \
		echo "⚠️ git-lfs not found! Please install it (e.g., 'brew install git-lfs' or 'sudo apt install git-lfs')."; \
	else \
		echo "✅ git-lfs is installed."; \
		echo "📦 Configuring Git LFS locally..."; \
		git lfs install --local; \
		git lfs pull; \
	fi
	@echo "🪝 Installing Git hooks..."
	@bash scripts/install-git-hooks.sh
	@echo "🎉 Setup complete! You're ready to build and test BillionBeers."

setup-ai-tools: ## Install RTK for local output compression (optional outside gateway sessions).
	brew install rtk

update-android-skills: ## Sync official Android skills (github.com/android/skills) into .claude/skills.
	@bash scripts/update-android-skills.sh

##@ Android builds and release
build: ## Assemble Android debug outputs, optionally scoped with MODULE=:module.
	$(GRADLE_RUNNER) $(MODULE_PREFIX)assembleDebug

install: ## Install the app with beerdetail and beerbrowse via bundletool local testing; MODULE=:module uses installDebug.
ifeq ($(MODULE_TRIMMED),)
	$(GRADLE_RUNNER) :app:bundleDebug
	@bash scripts/install-local-testing.sh
else
	$(GRADLE_RUNNER) $(MODULE_PREFIX)installDebug
endif

prepare-release-version: ## Advance the Android release version to today's date and next same-day sequence.
	python3 scripts/prepare_release_version.py --version-code-key billionbeers.versionCode --version-name-key billionbeers.versionName

bundle-release: prepare-release-version ## Update the release version, then assemble the App Bundle with both dynamic features; signing needs keystore.properties or STORE_FILE/STORE_PASSWORD/ALIAS/PASSWORD.
	@if [ ! -f keystore.properties ] && [ -z "$$STORE_FILE" ]; then \
		echo "⚠️  No signing config found: create keystore.properties (STORE_FILE, STORE_PASSWORD, ALIAS, PASSWORD)"; \
		echo "    or export those as environment variables. The .aab will be unsigned otherwise."; \
	fi
	$(GRADLE_RUNNER) :app:bundleRelease
	@echo "📦 Release bundle (bundles the :feature:beerdetail on-demand module): app/build/outputs/bundle/release/app-release.aab"

release-smoke: ## Run black-box launch and behavior smoke against the debug-signed, minified app.
	$(GRADLE_RUNNER) :app-release-smoke:atdApi35ReleaseSmokeAndroidTest
	$(GRADLE_RUNNER) :app:atdApi35ReleaseSmokeAndroidTest -PappTestBuildType=releaseSmoke -Pandroid.testInstrumentationRunnerArguments.class=com.simtop.billionbeers.ReleaseConfidenceSmokeTest
	$(GRADLE_RUNNER) :feature:beerdetail:assembleReleaseSmoke :feature:beerbrowse:assembleReleaseSmoke
	@bash scripts/verify-release-smoke-artifacts.sh
	@python3 scripts/check_apk_size_budget.py app/build/outputs/release-smoke/manifest.txt
	@python3 scripts/check_baseline_profile_mapping.py

##@ Desktop
desktop-test: ## Run deterministic real JVM data vertical-slice integration tests.
	$(GRADLE_RUNNER) :desktop-app:test

desktop-run: ## Read the local desktop catalog from the stable default data directory.
	$(GRADLE_RUNNER) :desktop-app:run

desktop-live: ## Fetch one catalog page from the API (explicit opt-in; pass BASE_URL=... to override).
	$(GRADLE_RUNNER) :desktop-app:run --args="--live $(if $(BASE_URL),--base-url $(BASE_URL),)"

desktop-package: ## Build the unsigned macOS arm64 Desktop DMG distribution.
	$(GRADLE_RUNNER) :desktop-app:packageDmg

desktop-package-test: ## Test the Desktop distribution verifiers without building a package.
	python3 scripts/test_verify_desktop_distribution.py
	python3 scripts/test_smoke_desktop_distribution.py

define verify_desktop_package
	@set -- "$(DESKTOP_DMG_DIR)"/*.dmg; \
	if [ "$$#" -ne 1 ] || [ ! -f "$$1" ]; then echo "Expected exactly one DMG under $(DESKTOP_DMG_DIR)" >&2; exit 1; fi; \
	python3 scripts/verify_desktop_distribution.py "$(DESKTOP_APP_DIR)" --dmg "$$1" $(1)
endef

desktop-package-smoke: desktop-package ## Verify the macOS arm64 DMG and smoke-test the app inside it.
	$(call verify_desktop_package,--smoke)

desktop-package-verify: desktop-package ## Build and structurally verify the macOS arm64 Desktop distribution.
	$(call verify_desktop_package)

##@ Web
web-image-proxy-test: ## Test the local Web image proxy without contacting the upstream CDN.
	python3 scripts/test_web_image_proxy.py

web-static-test: ## Test the generated Web static-distribution verifier.
	python3 scripts/test_verify_web_static.py
	python3 scripts/test_verify_web_release_artifacts.py

##@ Agent QA
export QA_HOST
export QA_QUERY = $(QUERY)
export QA_SCREEN = $(SCREEN)

.PHONY: qa-index qa-find qa-screen qa-validate qa-test
qa-index: ## Generate a source-backed screen/state index at build/qa/project.json.
	python3 skills/agent-qa/scripts/project_index.py generate

qa-find: ## Search visible text, symbols, selectors or states with QUERY=text and optional QA_HOST.
	python3 skills/agent-qa/scripts/project_index.py search

qa-screen: ## Show entry steps, source owners and available state recipes with SCREEN=id and optional QA_HOST.
	python3 skills/agent-qa/scripts/project_index.py show

qa-validate: ## Validate screen/source anchors, host bindings and state recipes.
	python3 skills/agent-qa/scripts/project_index.py validate

qa-test: ## Test portable QA behavior and project integration without an app build or device.
	python3 skills/agent-qa/scripts/test_project_index.py
	python3 scripts/test_qa_integration.py

##@ Web verification

.PHONY: web-smoke-test
web-smoke-test: ## Test browser-smoke transport completion and failure handling without a browser.
	node --test scripts/test_web_smoke_devtools.cjs

.PHONY: web-startup
web-startup: ## Measure five cold catalog loads from the verified Web distribution.
	python3 scripts/verify_web_release_artifacts.py --verify-packet "$(WEB_RELEASE_CONFIDENCE_DIR)"
	WEB_SMOKE_BROWSER="$(WEB_SMOKE_BROWSER)" node scripts/smoke_web_distribution.cjs "$(WEB_RELEASE_CONFIDENCE_DIR)/distribution" --startup

web-verify: web-smoke-test ## Run Web browser tests and verify the production static distribution.
	rm -rf "$(WEB_RELEASE_CONFIDENCE_DIR)"
	python3 scripts/test_verify_web_static.py
	python3 scripts/test_verify_web_release_artifacts.py
	$(BROWSER_TEST_ENV) $(GRADLE_RUNNER) :web-app:wasmJsBrowserTest --continue
	python3 .github/scripts/validate-test-lane-reports.py web
	# Remove the legacy bootstrap from Webpack output; Gradle also copies the resource entrypoint.
	rm -f web-app/build/kotlin-webpack/wasmJs/productionExecutable/index.html
	PATH="$(NODE_BIN_DIR):$$PATH" $(GRADLE_RUNNER) :web-app:wasmJsBrowserDistribution
	install -m 644 web-app/src/wasmJsMain/resources/index.html "$(WEB_DISTRIBUTION_DIR)/index.html"
	python3 scripts/verify_web_static.py "$(WEB_DISTRIBUTION_DIR)"
	WEB_SMOKE_BROWSER="$(WEB_SMOKE_BROWSER)" node scripts/smoke_web_distribution.cjs "$(WEB_DISTRIBUTION_DIR)"
	python3 scripts/verify_web_release_artifacts.py "$(WEB_DISTRIBUTION_DIR)" "$(WEB_RELEASE_CONFIDENCE_DIR)" --browser-smoke-passed

web-run: ## Start the local Wasm browser host and image proxy for manual Web QA.
	$(GRADLE_RUNNER) --stop
	@proxy_log="$$(mktemp -t billion-beers-web-proxy).log"; \
	cleanup() { if [ -n "$$proxy_pid" ]; then kill "$$proxy_pid" 2>/dev/null || true; wait "$$proxy_pid" 2>/dev/null || true; fi; rm -f "$$proxy_log"; }; \
	trap cleanup EXIT; trap 'exit 130' INT TERM; \
	if curl --silent --fail "http://127.0.0.1:8787/healthz" >/dev/null; then echo "Web image proxy port 8787 is already in use"; exit 1; fi; \
	python3 scripts/web-image-proxy.py >"$$proxy_log" 2>&1 & proxy_pid=$$!; \
	for attempt in $$(seq 1 50); do \
		if curl --silent --fail "http://127.0.0.1:8787/healthz" >/dev/null; then break; fi; \
		if ! kill -0 "$$proxy_pid" 2>/dev/null; then cat "$$proxy_log"; exit 1; fi; \
		sleep 0.1; \
	done; \
	if ! curl --silent --fail "http://127.0.0.1:8787/healthz" >/dev/null; then cat "$$proxy_log"; exit 1; fi; \
	PATH="$(NODE_BIN_DIR):$$PATH" $(GRADLE_RUNNER) :web-app:wasmJsBrowserDevelopmentRun

##@ iOS
ios-compile: ## Compile all shared modules for both supported Apple targets.
	$(GRADLE_RUNNER) :core-common:compileKotlinIosArm64 :beer-domain:api:compileKotlinIosArm64 :beer-domain:impl:compileKotlinIosArm64 :beer-domain:fakes:compileKotlinIosArm64 :beer-network:api:compileKotlinIosArm64 :beer-network:fixtures:compileKotlinIosArm64 :beer-network:compileKotlinIosArm64 :beer-storage:api:compileKotlinIosArm64 :beer-database:compileKotlinIosArm64 :beer-data:compileKotlinIosArm64 :shared:favorites:compileKotlinIosArm64 :shared:savedfilters:compileKotlinIosArm64 :shared:beerslist:compileKotlinIosArm64 :shared:beersearch:compileKotlinIosArm64 :shared:beerbrowse:compileKotlinIosArm64 :shared:beerdetail:compileKotlinIosArm64 :shared:app:compileKotlinIosArm64 :ios-shared:compileKotlinIosArm64 # gitleaks:allow
	$(GRADLE_RUNNER) :core-common:compileKotlinIosSimulatorArm64 :beer-domain:api:compileKotlinIosSimulatorArm64 :beer-domain:impl:compileKotlinIosSimulatorArm64 :beer-domain:fakes:compileKotlinIosSimulatorArm64 :beer-network:api:compileKotlinIosSimulatorArm64 :beer-network:fixtures:compileKotlinIosSimulatorArm64 :beer-network:compileKotlinIosSimulatorArm64 :beer-storage:api:compileKotlinIosSimulatorArm64 :beer-database:compileKotlinIosSimulatorArm64 :beer-data:compileKotlinIosSimulatorArm64 :shared:favorites:compileKotlinIosSimulatorArm64 :shared:savedfilters:compileKotlinIosSimulatorArm64 :shared:beerslist:compileKotlinIosSimulatorArm64 :shared:beersearch:compileKotlinIosSimulatorArm64 :shared:beerbrowse:compileKotlinIosSimulatorArm64 :shared:beerdetail:compileKotlinIosSimulatorArm64 :shared:app:compileKotlinIosSimulatorArm64 :ios-shared:compileKotlinIosSimulatorArm64

ios-framework: ## Link the shared iOS framework for simulator and device.
	$(GRADLE_RUNNER) :ios-shared:linkDebugFrameworkIosSimulatorArm64 :ios-shared:linkDebugFrameworkIosArm64

ios-test: ## Execute every configured KMP test on the Apple simulator.
	$(GRADLE_RUNNER) kmpIosSimulatorTest

ios-host-build: ## Build the unsigned iOS host for the arm64 simulator.
	xcodebuild -project iosApp/BillionBeers.xcodeproj -scheme BillionBeers -configuration Debug -sdk iphonesimulator -destination '$(IOS_HOST_DESTINATION)' -derivedDataPath iosApp/build/DerivedData CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO build

ios-host-run: ios-host-build ## Install and launch the iOS host on a booted or available simulator.
	@$(IOS_SIMULATOR_RESOLVE); \
	xcrun simctl boot "$$device" >/dev/null 2>&1 || true; \
	xcrun simctl bootstatus "$$device" -b; \
	xcrun simctl install "$$device" iosApp/build/DerivedData/Build/Products/Debug-iphonesimulator/BillionBeers.app; \
	xcrun simctl launch "$$device" com.simtop.billionbeers.ios

ios-simulator-stop: ## Shut down the configured iOS simulator while preserving its data.
	@$(IOS_SIMULATOR_RESOLVE); \
	xcrun simctl shutdown "$$device"

ios-simulator-open: ## Open the iOS Simulator app.
	open -a Simulator

ios-simulator-list: ## List available iOS simulator devices.
	xcrun simctl list devices available

ios-simulator-evidence: ## Create and independently verify unsigned iOS simulator evidence from existing outputs.
	rm -rf "$(IOS_SIMULATOR_CONFIDENCE_DIR)"
	python3 .github/scripts/validate-native-test-reports.py .
	python3 scripts/verify_ios_simulator_artifacts.py \
		iosApp/build/DerivedData/Build/Products/Debug-iphonesimulator/BillionBeers.app \
		. "$(IOS_SIMULATOR_CONFIDENCE_DIR)" \
		--destination "$(IOS_HOST_DESTINATION)"
	python3 scripts/verify_ios_simulator_artifacts.py --verify-packet "$(IOS_SIMULATOR_CONFIDENCE_DIR)"

##@ Cleanup
clean: ## Clean all build outputs.
	$(GRADLE_RUNNER) clean

deep-clean: ## Stop the daemon and remove checkout-local Gradle outputs.
	$(GRADLE_RUNNER) --stop
	find . -type d \( -name .git -o -name .claude -o -name rod -o -name node_modules -o -name gradle-user-home -o -name .temp_research -o -name worktrees \) -prune -o -type d \( -name .gradle -o -name build \) -prune -exec rm -rf '{}' +

##@ Unit tests and CI guards
# Pure-JVM modules have no testDebugUnitTest task, so they are invisible to the Android-flavored
# test invocation and must be listed here explicitly (:konsist has its own target).
JVM_TEST_MODULES := :testing-utils :snapshot-processor :desktop-app

# Kotlin/Wasm's ChromeHeadless launcher also accepts Chromium-compatible browsers. Prefer the
# installed Brave binary on macOS, while allowing CI and callers to override CHROME_BIN explicitly.
BRAVE_BROWSER_BIN := /Applications/Brave Browser.app/Contents/MacOS/Brave Browser
BROWSER_TEST_ENV = $(if $(CHROME_BIN),CHROME_BIN="$(CHROME_BIN)",$(shell if [ -x "$(BRAVE_BROWSER_BIN)" ]; then printf 'CHROME_BIN="%s"' "$(BRAVE_BROWSER_BIN)"; fi))
# The full graph includes the Compose Desktop Kotlin compiler task, whose classpath snapshot
# provider is not configuration-cache serializable on every CI host. Keep the unit-test gate
# deterministic until that upstream Gradle/Kotlin integration is fixed.
TEST_FLAGS := --no-configuration-cache

test: ## Run JVM/Android/browser unit suites and build-logic, or the registered tier for MODULE=:module.
ifeq ($(MODULE_TRIMMED),)
	@$(MAKE) --no-print-directory new-feature-module-test
	@$(MAKE) --no-print-directory release-version-test
	@python3 -I scripts/test_release_preflight.py
	@python3 .github/scripts/test_extract_failure_screenshots.py
	$(BROWSER_TEST_ENV) $(GRADLE_RUNNER) $(TEST_FLAGS) testDebugUnitTest $(addsuffix :test,$(JVM_TEST_MODULES)) kmpTest --continue
	@$(MAKE) --no-print-directory build-logic-test
else
	$(BROWSER_TEST_ENV) $(GRADLE_RUNNER) $(TEST_FLAGS) -PtestModule=$(MODULE_TRIMMED) testModule --continue
endif

.PHONY: release-version-test
release-version-test: ## Verify automatic release versions, date boundaries and Play limits without a build.
	python3 -I scripts/test_prepare_release_version.py

.PHONY: build-logic-test
build-logic-test: ## Run standalone convention-plugin tests without repeating app unit suites.
	$(BROWSER_TEST_ENV) $(GRADLE_RUNNER) -p build-logic "-Pkotlin.daemon.jvmargs=$(BUILD_LOGIC_KOTLIN_DAEMON_ARGS)" $(TEST_FLAGS) :convention:test --continue

CI_IMPACT_BASE ?= origin/master
GRADLE_PROFILE_DIR ?= build/reports/profile
GRADLE_PROFILE_OUTCOME ?= unknown
CI_IMPACT_EVIDENCE_DIR ?= build/reports/ci-impact-evidence

.PHONY: affected-tests ci-impact-shadow ci-gradle-profile-summary ci-impact-work
affected-tests: ## Report affected tests for the committed diff against CI_IMPACT_BASE.
	$(GRADLE_RUNNER) generateModuleGraph
	python3 -I .github/scripts/ci-impact-shadow.py --base "$(CI_IMPACT_BASE)"

ci-impact-shadow: affected-tests

ci-gradle-profile-summary: ## Summarize task work separately from wall time in Gradle profiles.
	python3 -I .github/scripts/summarize-gradle-profiles.py "$(GRADLE_PROFILE_DIR)" --outcome "$(GRADLE_PROFILE_OUTCOME)" --json build/reports/ci-task-timings/gradle-profiles.json

ci-impact-work: ## Compare impact candidates with measured test work without selecting tests.
	python3 -I .github/scripts/ci-impact-work.py "$(CI_IMPACT_EVIDENCE_DIR)" --json build/reports/ci-impact-work/report.json

.PHONY: ci-report-test
ci-report-test: ## Test CI diagnosis, evidence parsing, and incremental comment lifecycle.
	@$(MAKE) --no-print-directory qa-test qa-validate
	@$(MAKE) --no-print-directory make-help-test
	@$(MAKE) --no-print-directory release-version-test web-image-proxy-test
	@python3 -I scripts/test_release_preflight.py
	@python3 scripts/test_android_test_task.py
	@$(MAKE) --no-print-directory benchmark-budget-test
	@$(MAKE) --no-print-directory desktop-package-test
	@$(MAKE) --no-print-directory build-time-budget-test
	@python3 scripts/check_skill_format.py
	@python3 scripts/test_check_skill_format.py
	@python3 scripts/test_install_git_hooks.py
	@python3 scripts/check_dependabot_catalog_coverage.py
	@python3 scripts/test_check_dependabot_catalog_coverage.py
	@python3 -I scripts/test_check_gradle_warnings.py
	@python3 scripts/test_module_stability_report.py
	@python3 -m unittest discover -s .github/scripts -p 'test_*ci*.py'
	@python3 .github/scripts/test_detect_change_scope.py
	@python3 .github/scripts/test_ios_framework_build.py
	@python3 .github/scripts/test_update_ready_prs.py
	@python3 .github/scripts/test_validate_native_test_reports.py
	@python3 .github/scripts/test_validate_test_lane_reports.py
	@python3 scripts/test_verify_ios_simulator_artifacts.py
	@python3 .github/scripts/test_summarize_test_failures.py
	@python3 .github/scripts/test_report_master_ci_failure.py
	@python3 .github/scripts/test_dependabot_preparation.py
	@python3 .github/scripts/test_run_dependabot_preparation.py
	@python3 .github/scripts/test_dependency_graph_handoff.py
	@python3 .github/scripts/test_write_preparation_result.py
	@python3 .github/scripts/test_check_verification_metadata_update.py
	@python3 .github/scripts/test_merge_verification_metadata_platforms.py

test-tier-inventory: ## Write the informational test-tier ownership report.
	@bash .github/scripts/detect-change-scope.sh --self-test
	@python3 scripts/test-tier-inventory-test.py
	@bash scripts/test-tier-inventory.sh --output build/reports/test-tier-inventory.md
	@echo "📋 Test-tier inventory: build/reports/test-tier-inventory.md"

##@ Architecture and Compose analysis
konsist: ## Run Konsist architecture rules.
	$(GRADLE_RUNNER) :konsist:test

check-data-layer-boundary: ## Fail if a feature module's resolved compile classpath includes a data-layer module, even transitively (invariant 13's classpath backstop - konsist reads build-script text only).
	$(GRADLE_RUNNER) checkDataLayerClasspathBoundary

architecture-policy: ## Verify every resolved production project dependency against the checked-in architecture policy.
	$(GRADLE_RUNNER) verifyArchitectureGraph

compose-metrics: ## Regenerate Compose compiler stability/skippability reports into each module's build/compose_compiler.
	# --rerun-tasks so up-to-date modules re-emit; reports are opt-in (composeCompilerReports) to
	# keep them off the normal build. Read <module>/build/compose_compiler/*-composables.txt for
	# non-skippable composables and *-classes.txt for unstable classes; stabilise the genuinely
	# immutable ones via compose-stability.conf (see that file's header).
	$(GRADLE_RUNNER) --rerun-tasks -PcomposeCompilerReports=true $(if $(MODULE_TRIMMED),$(MODULE_TRIMMED):,)compileReleaseKotlin

##@ Android UI tests - connected
ui-test: ## Run connected Android tests (UI tests) on an already-running device/emulator.
	@android_test_task=$$(python3 scripts/android_test_task.py "$(UI_TEST_MODULE)" connected) && \
		$(GRADLE_RUNNER) "$$android_test_task" $(UI_TEST_ARGS)

ui-test-local: emulator-start ## Start/reuse the local resizable emulator, then run connected UI tests.
	@android_test_task=$$(python3 scripts/android_test_task.py "$(UI_TEST_MODULE)" connected) && \
		$(GRADLE_RUNNER) "$$android_test_task" $(UI_TEST_ARGS)

##@ Android emulators
# Local emulator lifecycle. Settings are explicit above and can be overridden with EMULATOR_*.
emulator-create: ## Create the local resizable emulator and install its system image if needed.
	@$(EMULATOR_RUN) create

emulator-recreate: ## Recreate the local emulator with current settings (wipes data; CONFIRM=1 required).
	@$(EMULATOR_RUN) recreate

emulator-start: ## Start/reuse the local resizable emulator and wait for Android to boot.
	@$(EMULATOR_RUN) start

emulator-stop: ## Stop the local resizable emulator.
	@$(EMULATOR_RUN) stop

emulator-status: ## Show local emulator settings and running state.
	@$(EMULATOR_RUN) status

emulator-delete: ## Delete the local emulator (wipes data; CONFIRM=1 required).
	@$(EMULATOR_RUN) delete

##@ Android UI tests - managed
ui-test-managed: ## Run instrumented tests on the ATD fast-lane managed device (boots/tears down its own emulator).
	@android_test_task=$$(python3 scripts/android_test_task.py "$(UI_TEST_MODULE)" atdApi35) && \
		$(GRADLE_RUNNER) "$$android_test_task" $(UI_TEST_RERUN_ARG) $(UI_TEST_ARGS)

ui-test-managed-newest: ## Run instrumented tests on the API 37 managed device (forward-compat lane).
	@android_test_task=$$(python3 scripts/android_test_task.py "$(UI_TEST_MODULE)" pixel9Api37) && \
		$(GRADLE_RUNNER) "$$android_test_task" $(UI_TEST_RERUN_ARG) $(UI_TEST_ARGS)

ui-test-managed-tablet: ## Run a selected app test on the API 35 Pixel Tablet (expanded-width coverage).
	$(GRADLE_RUNNER) :app:pixelTabletApi35DebugAndroidTest $(UI_TEST_RERUN_ARG) $(UI_TEST_ARGS)

ui-test-managed-ci: ## Run what CI runs per push: the ATD fast lane, every opted-in module.
	$(GRADLE_RUNNER) ciGroupDebugAndroidTest ciGroupAndroidDeviceTest $(UI_TEST_ARGS)

ui-test-managed-all: ## Run instrumented tests on both managed devices, every opted-in module.
	$(GRADLE_RUNNER) allDevicesDebugAndroidTest allDevicesAndroidDeviceTest $(UI_TEST_ARGS)

##@ Screenshots
compose-preview: ## Render the Favorites empty state with Android CLI. Override MODULE and COMPOSE_PREVIEW_FQN for other targets.
	LC_ALL=en_US.UTF-8 LANG=en_US.UTF-8 JAVA_TOOL_OPTIONS="$${JAVA_TOOL_OPTIONS:+$$JAVA_TOOL_OPTIONS }-Duser.language=en -Duser.country=US" \
		android preview render "$(if $(MODULE_TRIMMED),$(MODULE_TRIMMED),:feature:favorites)" \
		--fqn="$(COMPOSE_PREVIEW_FQN)" --component-tree --output="$(COMPOSE_PREVIEW_OUTPUT)"

.PHONY: design-review-capture design-review-test

design-review-capture: ## Freeze configured UI screenshots and their source provenance for a design review.
	python3 skills/ui-design-review/scripts/review.py capture --config qa/design-review.json --screen "$(DESIGN_REVIEW_SCREEN)" --output "$(DESIGN_REVIEW_OUTPUT)" --run "$(DESIGN_REVIEW_RUN)"

design-review-test: ## Test UI review evidence validation and offline report generation without Gradle.
	python3 skills/ui-design-review/scripts/test_review.py

screenshot-record: ## Record golden images for Paparazzi.
	$(GRADLE_RUNNER) $(MODULE_PREFIX)recordPaparazziDebug

screenshot-verify: screenshot-verify-run ## Verify screenshots and check the executed preview inventory against its reviewed baseline.
	python3 .github/scripts/check-screenshot-inventory.py "$(SCREENSHOT_INVENTORY_DIR)" config/screenshot-inventory.tsv $(SCREENSHOT_SCOPED)

screenshot-inventory-record: screenshot-verify-run ## Update the reviewed preview inventory after an intentional preview change.
	python3 .github/scripts/check-screenshot-inventory.py "$(SCREENSHOT_INVENTORY_DIR)" config/screenshot-inventory.tsv --update $(SCREENSHOT_SCOPED)

screenshot-verify-run:
	rm -rf "$(SCREENSHOT_INVENTORY_DIR)"
	mkdir -p "$(SCREENSHOT_INVENTORY_DIR)"
	$(GRADLE_RUNNER) $(MODULE_PREFIX)verifyPaparazziDebug -Pbillionbeers.screenshot.inventory="$(abspath $(SCREENSHOT_INVENTORY_DIR))/" --rerun-tasks --continue

screenshot-clean: ## Clean and re-record golden images.
	$(GRADLE_RUNNER) clean $(MODULE_PREFIX)recordPaparazziDebug

##@ Static analysis and formatting
lint: ## Run static analysis (Detekt).
	$(GRADLE_RUNNER) $(MODULE_PREFIX)detekt

android-lint: ## Run Android Lint over the app and its whole library graph (checkDependencies), gated by app/lint-baseline.xml.
	$(GRADLE_RUNNER) :app:lintDebug

docs-check: ## Check repository-relative Markdown links and generated README content offline.
	python3 scripts/check_markdown_links.py

detekt-baseline: ## Re-baseline Detekt (all modules, or MODULE=:foo). ALWAYS review the diff - a baseline is a suppression, and regenerating one to silence a NEW finding buries it.
	$(GRADLE_RUNNER) $(MODULE_PREFIX)detektBaseline

format: ## Apply code formatting (Spotless).
	$(GRADLE_RUNNER) $(MODULE_PREFIX)spotlessApply

check: ## Run the Gradle check lifecycle, optionally scoped with MODULE=:module.
	$(GRADLE_RUNNER) $(MODULE_PREFIX)check

check-duplicates: ## Check for duplicate classes in the dependency graph.
	$(GRADLE_RUNNER) $(MODULE_PREFIX)checkDebugDuplicateClasses

check-unused-deps: ## Check Android dependencies for potential unused entries (defaults to :app).
	$(GRADLE_RUNNER) -PcheckUnusedDependencies=$(UNUSED_DEPS_MODULE) $(UNUSED_DEPS_MODULE):detectUnusedDependencies

##@ Dependencies and verification metadata
dependency-guard: ## Verify the app's release runtime dependency graph against its committed baseline.
	$(GRADLE_RUNNER) :app:dependencyGuard

DEPENDENCY_API_DIR ?= $(CURDIR)/build/dependency-api
JAPICMP ?= $(DEPENDENCY_API_DIR)/japicmp.jar

.PHONY: dependency-api-graphs dependency-api-inputs dependency-api-check dependency-api-test
dependency-api-graphs: ## Resolve base/candidate release graphs including on-demand features; requires BASE_SHA.
	@test -n "$(BASE_SHA)"
	bash .github/scripts/export-dependency-api-graphs.sh "$(BASE_SHA)" "$(DEPENDENCY_API_DIR)" $(GRADLE_RUNNER)

dependency-api-inputs: ## Compile and export release consumers, platform classes, and both dependency graphs.
	$(GRADLE_RUNNER) --no-configuration-cache -I .github/scripts/resolve-dependency-api-artifacts.init.gradle \
		-PdependencyApiOldGraph="$(DEPENDENCY_API_DIR)/before.txt" \
		-PdependencyApiNewGraph="$(DEPENDENCY_API_DIR)/after.txt" \
		-PdependencyApiOutput="$(DEPENDENCY_API_DIR)/artifacts" :app:resolveDependencyApiArtifacts

dependency-api-check: ## Report full dependency ABI changes; fail on observed consumer linkage regressions.
	python3 -I .github/scripts/check-dependency-api.py --old-graph "$(DEPENDENCY_API_DIR)/before.txt" \
		--new-graph "$(DEPENDENCY_API_DIR)/after.txt" --artifacts "$(DEPENDENCY_API_DIR)/artifacts" --japicmp "$(JAPICMP)"

dependency-api-test: ## Test the dependency guard against compiled binary incompatibility fixtures; requires JAPICMP.
	python3 -I .github/scripts/test-check-dependency-api.py
	JAPICMP="$(JAPICMP)" python3 -I .github/scripts/test_dependency_linkage.py

dependency-guard-baseline: ## Re-baseline the dependency graph after an intentional change (review the diff before committing).
	$(GRADLE_RUNNER) :app:dependencyGuardBaseline

.PHONY: dependency-guard-baseline-unverified
dependency-guard-baseline-unverified: ## Re-baseline after reviewing an intentional coordinate change; bypasses dependency verification.
	$(GRADLE_RUNNER) --dependency-verification off :app:dependencyGuardBaseline

check-gradle-compatibility-flags: ## Check debug assembly, release dependencies and minification with current AGP defaults.
	@bash scripts/check-gradle-compatibility-flags.sh

# The task set mirrors every root-build task CI executes plus assembleDebug for local builds - the
# ledger only covers configurations a build actually resolves, so anything CI runs must be resolved
# here or CI fails verification. This includes the pure-JVM snapshot processor, architecture
# classpath checks, and the standalone minified-app smoke test; naming them explicitly keeps this
# reference graph auditable even when another task currently resolves the same artifacts.
#
# Two passes on purpose, mirroring CI's separate lanes: writes merge into the existing file, and
# combining :app:lintDebug with verifyPaparazziDebug in ONE invocation trips Gradle's
# implicit-dependency validation on generatePaparazziTest outputs (a combination CI never runs).
# Don't add broader tasks (e.g. root assembleDebugAndroidTest) for the same reason.
#
# build-logic's convention tests run as a separate Gradle build (`-p build-logic`). That build has no
# verification-metadata.xml of its own, so it is not governed by this root ledger; invoking it here
# would execute tests without adding root-ledger coverage. ADR 0007 records that boundary.
#
# The candidate target is the production writer. The reference remains available for diagnostics
# and controlled comparisons; both include the same native task inventory on macOS.
#
# ideSyncArtifacts is the deliberate exception to "mirrors what CI executes": it resolves what
# Android Studio's sync needs and no build does, which the CI graph by definition cannot cover. It
# reads the bundled Groovy version off the running distribution, so a Gradle upgrade re-records the
# right coordinates instead of leaving the ledger pinned to the old ones (ADR 0007).
# The jvmargs override is needed because these are no-configuration-cache builds of the whole
# graph; the default 2g heap GC-thrashes.
# ORDER MATTERS after a dependency bump: :app:dependencyGuard below fails on a stale baseline and
# aborts the regen before the ledger is written. Run `make dependency-guard-baseline` first (the
# regen workflow does this automatically on Dependabot branches - ADR 0007).
VERIFICATION_WRITE_FLAGS := --write-verification-metadata sha256 --no-configuration-cache --continue \
	"-Dorg.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=1g -XX:+HeapDumpOnOutOfMemoryError -Dfile.encoding=UTF-8"
VERIFICATION_METADATA_PASS_ONE := \
	help spotlessCheck detekt :app:lintDebug :app:dependencyGuard ideSyncArtifacts
VERIFICATION_METADATA_PASS_TWO := \
	assembleDebug testDebugUnitTest :konsist:test :core-common:jvmTest :core-common:allMetadataJar :core-common:testAndroidHostTest :beer-domain:fakes:jvmTest :beer-domain:fakes:allMetadataJar :beer-domain:fakes:testAndroidHostTest :beer-network:api:jvmTest :beer-network:api:allMetadataJar :beer-network:api:testAndroidHostTest :testing-utils:test \
	:snapshot-processor:test checkDataLayerClasspathBoundary verifyArchitectureGraph \
	verifyPaparazziDebug jacocoRootReport
VERIFICATION_METADATA_REFERENCE_DEBUG_DEVICE_TASKS := ciGroupDebugAndroidTest ciGroupAndroidDeviceTest
VERIFICATION_METADATA_REFERENCE_SMOKE_DEVICE_TASKS := \
	:app-release-smoke:atdApi35ReleaseSmokeAndroidTest \
	:app:atdApi35ReleaseSmokeAndroidTest
ifeq ($(shell uname -s),Darwin)
VERIFICATION_METADATA_NATIVE_TASK_SEPARATOR := :
VERIFICATION_METADATA_NATIVE_TASK_TWO = $(VERIFICATION_METADATA_NATIVE_TASK_SEPARATOR)$(1)$(VERIFICATION_METADATA_NATIVE_TASK_SEPARATOR)$(2)
VERIFICATION_METADATA_NATIVE_TASK_THREE = $(VERIFICATION_METADATA_NATIVE_TASK_SEPARATOR)$(1)$(VERIFICATION_METADATA_NATIVE_TASK_SEPARATOR)$(2)$(VERIFICATION_METADATA_NATIVE_TASK_SEPARATOR)$(3)
VERIFICATION_METADATA_NATIVE_TASKS := \
	$(call VERIFICATION_METADATA_NATIVE_TASK_TWO,desktop-app,checkRuntime) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_TWO,core-common,compileKotlinIosArm64) $(call VERIFICATION_METADATA_NATIVE_TASK_THREE,beer-domain,api,compileKotlinIosArm64) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_THREE,beer-domain,fakes,compileKotlinIosArm64) $(call VERIFICATION_METADATA_NATIVE_TASK_THREE,beer-network,api,compileKotlinIosArm64) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_THREE,beer-network,fixtures,compileKotlinIosArm64) $(call VERIFICATION_METADATA_NATIVE_TASK_TWO,beer-network,compileKotlinIosArm64) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_THREE,beer-storage,api,compileKotlinIosArm64) $(call VERIFICATION_METADATA_NATIVE_TASK_TWO,beer-database,compileKotlinIosArm64) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_TWO,beer-data,compileKotlinIosArm64) $(call VERIFICATION_METADATA_NATIVE_TASK_TWO,ios-shared,compileKotlinIosArm64) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_TWO,core-common,compileKotlinIosSimulatorArm64) $(call VERIFICATION_METADATA_NATIVE_TASK_THREE,beer-domain,api,compileKotlinIosSimulatorArm64) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_THREE,beer-domain,fakes,compileKotlinIosSimulatorArm64) $(call VERIFICATION_METADATA_NATIVE_TASK_THREE,beer-network,api,compileKotlinIosSimulatorArm64) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_THREE,beer-network,fixtures,compileKotlinIosSimulatorArm64) $(call VERIFICATION_METADATA_NATIVE_TASK_TWO,beer-network,compileKotlinIosSimulatorArm64) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_THREE,beer-storage,api,compileKotlinIosSimulatorArm64) $(call VERIFICATION_METADATA_NATIVE_TASK_TWO,beer-database,compileKotlinIosSimulatorArm64) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_TWO,beer-data,compileKotlinIosSimulatorArm64) $(call VERIFICATION_METADATA_NATIVE_TASK_TWO,ios-shared,compileKotlinIosSimulatorArm64) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_TWO,ios-shared,linkDebugFrameworkIosSimulatorArm64) $(call VERIFICATION_METADATA_NATIVE_TASK_TWO,ios-shared,linkDebugFrameworkIosArm64) \
	$(call VERIFICATION_METADATA_NATIVE_TASK_TWO,core-common,iosSimulatorArm64Test) $(call VERIFICATION_METADATA_NATIVE_TASK_TWO,beer-network,iosSimulatorArm64Test) $(call VERIFICATION_METADATA_NATIVE_TASK_TWO,beer-database,iosSimulatorArm64Test) $(call VERIFICATION_METADATA_NATIVE_TASK_TWO,ios-shared,iosSimulatorArm64Test) \
	$(foreach module,favorites savedfilters beerslist beersearch beerbrowse beerdetail app,$(call VERIFICATION_METADATA_NATIVE_TASK_TWO,shared:$(module),compileKotlinIosArm64)) \
	$(foreach module,favorites savedfilters beerslist beersearch beerbrowse beerdetail app,$(call VERIFICATION_METADATA_NATIVE_TASK_TWO,shared:$(module),compileKotlinIosSimulatorArm64))
else
VERIFICATION_METADATA_NATIVE_TASKS :=
endif
VERIFICATION_METADATA_CANDIDATE_DEBUG_DEVICE_TASKS := \
	:app:assembleDebugAndroidTest \
	:beer-database:assembleAndroidDeviceTest \
	:feature:beerbrowse:assembleDebugAndroidTest \
	:feature:beerdetail:assembleDebugAndroidTest \
	:feature:beerslist:assembleDebugAndroidTest \
	:feature:beersearch:assembleDebugAndroidTest \
	:app-release-smoke:assembleReleaseSmoke
VERIFICATION_METADATA_CANDIDATE_SMOKE_DEVICE_TASKS := \
	:app:assembleReleaseSmoke \
	:app:assembleReleaseSmokeAndroidTest

.PHONY: verification-metadata-format
verification-metadata-format: ## Apply formatting inside the guarded metadata-writing preparation sequence.
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) spotlessApply

verification-metadata: verification-metadata-candidate ## Regenerate verification metadata with the candidate graph (ADR 0007).

verification-metadata-reference: ## Run the complete reference metadata graph, including managed-device execution.
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) $(VERIFICATION_METADATA_PASS_ONE)
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) \
		$(VERIFICATION_METADATA_PASS_TWO) $(VERIFICATION_METADATA_REFERENCE_DEBUG_DEVICE_TASKS)
ifneq ($(strip $(VERIFICATION_METADATA_NATIVE_TASKS)),)
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) $(VERIFICATION_METADATA_NATIVE_TASKS)
endif
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) -PappTestBuildType=releaseSmoke \
		$(VERIFICATION_METADATA_REFERENCE_SMOKE_DEVICE_TASKS)

verification-metadata-candidate: ## Run the complete candidate metadata graph with explicit test APK assembly.
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) $(VERIFICATION_METADATA_PASS_ONE)
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) \
		$(VERIFICATION_METADATA_PASS_TWO) $(VERIFICATION_METADATA_CANDIDATE_DEBUG_DEVICE_TASKS)
ifneq ($(strip $(VERIFICATION_METADATA_NATIVE_TASKS)),)
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) $(VERIFICATION_METADATA_NATIVE_TASKS)
endif
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) -PappTestBuildType=releaseSmoke \
		$(VERIFICATION_METADATA_CANDIDATE_SMOKE_DEVICE_TASKS)

.PHONY: verification-metadata-lane
VERIFICATION_METADATA_LINUX_PASS_TWO := \
	assembleDebug testDebugUnitTest :konsist:test checkDataLayerClasspathBoundary \
	verifyArchitectureGraph verifyPaparazziDebug jacocoRootReport :desktop-app:test

verification-metadata-lane: ## Resolve one cold platform lane for guarded metadata preparation (LANE=linux|web|managed|apple).
ifeq ($(LANE),linux)
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) $(VERIFICATION_METADATA_PASS_ONE)
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) $(VERIFICATION_METADATA_LINUX_PASS_TWO) \
		kmpJvmTest kmpMetadata kmpAndroidHostTest \
		$(addsuffix :test,$(JVM_TEST_MODULES))
else ifeq ($(LANE),web)
	$(BROWSER_TEST_ENV) $(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) \
		kmpBrowserTest
	PATH="$(NODE_BIN_DIR):$$PATH" $(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) :web-app:wasmJsBrowserDistribution
else ifeq ($(LANE),managed)
ifeq ($(MODE),candidate)
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) $(VERIFICATION_METADATA_CANDIDATE_DEBUG_DEVICE_TASKS)
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) -PappTestBuildType=releaseSmoke $(VERIFICATION_METADATA_CANDIDATE_SMOKE_DEVICE_TASKS)
else
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) $(VERIFICATION_METADATA_REFERENCE_DEBUG_DEVICE_TASKS)
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) :app-release-smoke:atdApi35ReleaseSmokeAndroidTest
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) -PappTestBuildType=releaseSmoke \
		-Pandroid.testInstrumentationRunnerArguments.class=com.simtop.billionbeers.ReleaseConfidenceSmokeTest \
		:app:atdApi35ReleaseSmokeAndroidTest :feature:beerdetail:assembleReleaseSmoke :feature:beerbrowse:assembleReleaseSmoke
endif
else ifeq ($(LANE),apple)
	$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS) :desktop-app:checkRuntime
	IOS_HOST_WRITE_VERIFICATION_METADATA=1 $(MAKE) GRADLE_RUNNER='$(GRADLE_RUNNER) $(VERIFICATION_WRITE_FLAGS)' ios-compile ios-framework ios-host-build ios-test
else
	@echo "Unknown metadata preparation lane: $(LANE)" >&2; exit 2
endif

##@ Repository reports
health: ## Generate current Markdown and JSON health reports under build/reports/health.
	@bash scripts/health-report.sh --run --json build/reports/health/health.json build/reports/health/report.md
	@echo "📊 Markdown: build/reports/health/report.md"
	@echo "📊 JSON:     build/reports/health/health.json"

module-graph: ## Generate JSON and an interactive webpage for direct Gradle project dependencies.
	$(GRADLE_RUNNER) generateModuleGraph
	@echo "🧭 JSON: build/reports/module-graph/modules.json"
	@if [ -n "$(MODULE_TRIMMED)" ]; then \
		encoded=$$(python3 -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "$(MODULE_TRIMMED)"); \
		echo "🌐 HTML: file://$(CURDIR)/build/reports/module-graph/index.html#module=$$encoded&focus=1"; \
	else \
		echo "🌐 HTML: file://$(CURDIR)/build/reports/module-graph/index.html"; \
	fi

metro-graph: ## Generate Metro's DI binding graph (not the Gradle module graph).
	$(GRADLE_RUNNER) --rerun-tasks -Pmetro.reportsDestination=reports/metro :app:generateMetroGraphHtml
	@echo "💉 Metro analysis: app/build/reports/metro/analysis.json"
	@echo "🌐 Metro HTML:    file://$(CURDIR)/app/build/reports/metro/html/index.html"

architecture-report: module-graph metro-graph ## Generate both the Gradle module graph and Metro DI graph.
	@echo "✅ Architecture reports generated: module edges describe Gradle projects; Metro describes DI bindings."

repo-doctor: ## Verify read-only GitHub repository settings and CODEOWNERS coverage.
	@REPO="$(REPO)" BRANCH="$(BRANCH)" bash scripts/repo-doctor.sh

##@ Performance and baseline profiles
.PHONY: benchmark-budget-test
benchmark-budget-test: ## Test startup-budget parsing and fresh-report selection without a device.
	python3 scripts/test_benchmark_budget.py

.PHONY: build-time-budget-test
build-time-budget-test: ## Test build-time budget sample validation and scenario paths.
	python3 scripts/test_build_budget.py

benchmark-micro: ## Run microbenchmarks on a connected device.
	$(GRADLE_RUNNER) :benchmark:microbenchmark:connectedCheck

benchmark-macro: ## Run macrobenchmarks on a connected device.
	$(GRADLE_RUNNER) :benchmark:macrobenchmark:connectedCheck

benchmark-check: ## Run macrobenchmarks and enforce startup budget on the reference Pixel 8, API 37.
	@set -e; \
	chmod +x scripts/check-benchmark-budget.sh; \
	marker=$$(mktemp "$${TMPDIR:-/tmp}/benchmark-check.XXXXXX"); \
	trap 'rm -f "$$marker"' EXIT; \
	touch "$$marker"; \
	$(GRADLE_RUNNER) :benchmark:macrobenchmark:connectedCheck; \
	output_dir=benchmark/macrobenchmark/build/outputs/connected_android_test_additional_output; \
	if [ ! -d "$$output_dir" ]; then echo "error: benchmark output directory not found: $$output_dir" >&2; exit 1; fi; \
	candidates=$$(find "$$output_dir" -type f -iname "*-benchmarkData.json" -newer "$$marker" -print); \
	count=$$(printf '%s\n' "$$candidates" | awk 'NF { count++ } END { print count+0 }'); \
	if [ "$$count" -ne 1 ]; then \
		echo "error: expected exactly one fresh benchmarkData.json after this run; found $$count." >&2; \
		if [ -n "$$candidates" ]; then printf 'Candidates:\n%s\n' "$$candidates" >&2; fi; \
		exit 1; \
	fi; \
	./scripts/check-benchmark-budget.sh "$$candidates"

generate-baseline: ## Generate Baseline Profiles for the app (needs a booted device/emulator).
	$(GRADLE_RUNNER) :app:generateBaselineProfile

gradle-benchmark: ## Run Gradle Profiler with a specific scenario. Usage: make gradle-benchmark SCENARIO=clean_build_warm
	gradle-profiler --benchmark --scenario-file ./benchmark.scenarios $(SCENARIO)

build-budget: ## Measure build times and check them against config/build-time-budget.txt. Local only - see ADR 0011.
	@command -v gradle-profiler >/dev/null 2>&1 || \
		{ echo "❌ gradle-profiler not found. Install it with 'brew install gradle-profiler'." >&2; exit 1; }
	@echo "⏱  Measuring build times (~15-20 min). Close other heavy processes - this measures your machine."
	@rm -rf profile-out/baseline
	gradle-profiler --benchmark --scenario-file ./benchmark.scenarios \
		--warmups $(BUILD_BUDGET_WARMUPS) --iterations $(BUILD_BUDGET_ITERATIONS) \
		--output-dir profile-out/baseline
	@bash scripts/check-build-budget.sh profile-out/baseline/benchmark.csv

build-budget-check: ## Re-check the last build-budget measurement without re-measuring.
	@bash scripts/check-build-budget.sh profile-out/baseline/benchmark.csv

##@ Coverage
jacoco-report: ## Generate the unified Jacoco coverage report.
	$(GRADLE_RUNNER) jacocoRootReport

coverage-check: ## Fail if line coverage dropped below config/coverage-floor.txt (the high-water ratchet).
	$(GRADLE_RUNNER) jacocoRootReport
	@bash scripts/coverage-check.sh

.PHONY: quality-compass mutation-forge
COMPASS_THRESHOLD ?= 8
FORGE_ARGS ?= --all --scan

quality-compass: jacoco-report ## Score Kotlin functions and write a JSON report.
	@python3 scripts/run-quality-tool.py kotlin-quality-compass --project . --all --reuse-coverage \
		--coverage-report build/reports/jacoco/jacocoRootReport/jacocoRootReport.xml \
		--threshold "$(COMPASS_THRESHOLD)" --format json --output build/reports/quality-compass/report.json

mutation-forge: ## Scan for Kotlin mutation sites, or run a focused experiment with FORGE_ARGS.
	@python3 scripts/run-quality-tool.py kotlin-mutation-forge --project . \
		--exclude-path '.claude/worktrees/**' $(FORGE_ARGS)

##@ Documentation
update-docs: ## Update README.md with the latest library versions from the catalog.
	@chmod +x scripts/update_readme_versions.sh
	@./scripts/update_readme_versions.sh

##@ Play Store assets
release-preflight: ## Validate release notes for the current Android version code.
	python3 scripts/release_preflight.py

store-frames: ## Render marketing store frames from the captured screenshots. Usage: make store-frames [LOCALE=en-US]
	@bash scripts/store-frames.sh $(if $(strip $(LOCALE)),$(LOCALE),en-US)

.PHONY: play-listing-test
play-listing-test: ## Test listing image validation and capture script syntax on macOS.
	@python3 scripts/test_check_play_screenshots.py
	@bash -n scripts/play-listing.sh scripts/store-frames.sh

play-listing-check: ## Validate the Play Store listing assets against Play's limits.
	@bash scripts/play-listing.sh check

play-listing-capture: ## Prepare Play screenshots. PROFILE=phone|seven-inch|ten-inch|foldable; ANDROID_SERIAL selects the device.
	@bash scripts/play-listing.sh prepare $(if $(strip $(PROFILE)),$(PROFILE),phone)

play-listing-reset: ## Restore a device after `make play-listing-capture`.
	@bash scripts/play-listing.sh reset

##@ Scaffolding
.PHONY: new-feature-module-test
new-feature-module-test: ## Test paired Android/shared feature scaffolding in isolated fixtures.
	python3 -I scripts/test_new_feature_module.py

new-feature-module: ## Scaffold feature/<NAME> and shared/<NAME>. Usage: make new-feature-module NAME=favorites [PASCAL=Favorites]
	@bash scripts/new-feature-module.sh "$(NAME)" "$(PASCAL)"

new-dev-app: ## Scaffold a standalone app-dev-<FEATURE> module. Usage: make new-dev-app FEATURE=beerdetail [PASCAL=BeerDetail] [GRADLE_PATH=:feature:beerdetail]
	@chmod +x scripts/new-dev-app.sh
	@./scripts/new-dev-app.sh "$(FEATURE)" "$(PASCAL)" "$(GRADLE_PATH)"

##@ Optional local tools
install-profiler: ## Install gradle-profiler via Homebrew.
	brew install gradle-profiler

install-diffuse: ## Install diffuse tool for APK analysis.
	./snapshot-testing/src/main/java/com/simtop/billionbeers/snapshot/testing/install-diffuse.sh

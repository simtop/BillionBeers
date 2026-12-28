# Application icons

The splash mug in `core/designsystem/src/main/res/drawable/brand_beer.xml` is the vector
master for iOS, macOS and Web. Its flat paths use the day palette in
`core/designsystem/src/main/res/values/brand_colors.xml`. Keep that file and the paths
together when updating the mark. The generator assumes a 108-unit viewport with the
handle on the right. It centers the visible bounds on a dark brown background and
leaves room around the foam and handle for platform masks.

The same export writes the decorative catalog mug to
`shared/app/src/commonMain/composeResources/drawable/beer_placeholder.xml` with literal day colors.
Run `make desktop-test` and inspect the compact and expanded rows under `desktop-app/build/qa/`.

Run `swift scripts/export-icons.swift` from the repository root on macOS with Xcode.
The script uses AppKit and iconutil. It reads flat filled paths only. If the vector
gains groups, gradients or strokes, update the exporter before regenerating.
Inspect the outputs at small sizes, then commit the files with their source changes.

| Host | Output | Verification |
| --- | --- | --- |
| iOS 17+ | Opaque 1024 px RGB image in `iosApp/BillionBeers/Assets.xcassets/AppIcon.appiconset`. Xcode creates device icons. | Run `make ios-host-build ios-test ios-simulator-evidence`. Install with `make ios-host-run` and inspect the Home Screen. |
| macOS | `desktop-app/icons/BillionBeers.icns` with 1× and 2× representations from 16 to 512 points. The shaped tile has a transparent margin. | Run `make desktop-package-test desktop-package-verify desktop-package-smoke`. Check the app in the mounted DMG and the Dock. |
| Web | `web-app/src/wasmJsMain/resources/favicon.png` (32 px) and `apple-touch-icon.png` (180 px). Keep links relative. | Run `make web-static-test web-verify`. Check the production distribution under a subpath in a fresh browser profile. |

The Android launcher retains its existing 192 px photo and round PNG in
`app/src/main/res/mipmap-xxxhdpi`. These images have no separate foreground, background
or monochrome layer. Adaptive and themed icons would require choosing a new launcher
treatment and testing masks. The catalog app's adaptive icon belongs to a different app.

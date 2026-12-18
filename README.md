# Album Widget

Puts a Google Photos album on your home screen. Tap the widget to swipe through
the album; the widget keeps showing whichever photo you were on when you left.

- `android/` is the Android app (Kotlin). Build with `./gradlew assembleDebug`.
- `ios/` is the iPhone app and widget (SwiftUI + WidgetKit). The Xcode project is
  generated from `ios/project.yml` with XcodeGen.
- `.github/workflows/build.yml` builds both on every push to `main`.

## Setup in the app

1. In Google Photos, open the album, tap Share, then Create link.
2. Paste the link into the app.
3. Add the "Album Widget" widget to your home screen.

Long-press a photo in the app to refresh or change the album.

The app reads the album's public share page, which is not an official Google
API. It reads up to about 300 photos and could stop working if Google changes
that page.

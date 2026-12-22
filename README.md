# Album Widget

Puts a Google Photos album on your home screen. Tap the widget to swipe through
the album; the widget keeps showing whichever photo you were on when you left.

- `android/` is the Android app (Kotlin). Build with `./gradlew assembleDebug`.
- `ios/` is the iPhone app and widget (SwiftUI + WidgetKit). The Xcode project is
  generated from `ios/project.yml` with XcodeGen.
- `.github/workflows/build.yml` builds both on every push to `main`, and publishes
  a release when the version number in `android/app/build.gradle.kts` is new.

## Setup in the app

1. In Google Photos, open the album, tap Share, then Create link.
2. Paste the link into the app.
3. Add the "Album Widget" widget to your home screen.

Long-press a photo in the app to crop it for the widget, refresh, or change the
album. Cropping only changes what the widget shows; the photo in the app and in
Google Photos stays whole.

## New photos

The same long-press menu has a "Check for new photos" setting: Off, Every hour
(the default), Every 6 hours, or Once a day. At that pace the album is read again
in the background, and when photos have been added the widget moves to the newest
one. The app also re-reads the album each time you open it. The phone decides the
exact timing, so a check can run later than the pace you picked.

The app reads the album's public share page, which is not an official Google
API. It reads up to about 300 photos and could stop working if Google changes
that page.

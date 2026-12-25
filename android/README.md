# Peats Fast for Android

Kotlin and Jetpack Compose, with Google's Material 3 Expressive components and your wallpaper's colours.

## Build

Needs JDK 17 or newer and the Android SDK (installing Android Studio gives you both).

```bash
./gradlew assembleRelease
```

The app is written to `app/build/outputs/apk/release/app-release.apk`. Or open this folder in Android Studio.

### Signing

Android only installs an update that is signed with the same key as the installed app. The key is not in this
repository. To use yours, put it in this folder with a `keystore.properties` next to it. Git ignores both.

```properties
storeFile=personal.jks
storePassword=…
keyAlias=…
keyPassword=…
```

Without it, the build is signed with your computer's debug key.

## Test

```bash
./gradlew testDebugUnitTest
```

This includes a run of the whole app against simulated headphones. Pictures of the screen land in `app/build/screens`.

## Vibration

The app drives the motor itself, up to full power, instead of using Android's touch feedback, which is faint on
Samsung phones. Choose Strong, Light or Off at the bottom of the screen. Each noise control mode feels different.
If it's still weak, raise **Settings > Sounds and vibration > Vibration intensity > Media**. Power saving can turn vibration off.

## If something doesn't work

Tap **Copy diagnostics** right after trying it. It contains the last messages to and from the headphones.

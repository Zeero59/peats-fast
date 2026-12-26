# Peats Fast

Controls for SoundPEATS Space Pro headphones. Two separate apps that speak the same protocol:

- `android/`: Kotlin, Jetpack Compose, Material 3 Expressive.
- `linux/`: C++20, Qt 6, Kirigami, BlueZ over D-Bus. For CachyOS and Arch with KDE Plasma.

`Protocol.kt`, `SpacePro.kt` and `Session.kt` match `linux/src/protocol.*` and `linux/src/session.*`.
Change them together.

## Build and test

Android needs JDK 17 or newer and the Android SDK with platform 37.1. Point `ANDROID_HOME` at the SDK, or write
`android/local.properties` with `sdk.dir=…`.

```bash
cd android && ./gradlew testDebugUnitTest assembleRelease
```

Linux, on Arch or CachyOS. The packages, then the package build, then the tests:

```bash
sudo pacman -S --needed base-devel git cmake qt6-base qt6-declarative kirigami kirigami-addons qqc2-desktop-style kstatusnotifieritem kwindowsystem bluez python-dbus python-gobject
```

```bash
cd linux/arch && makepkg -si
```

```bash
cd linux && cmake -B build && cmake --build build && ctest --test-dir build --output-on-failure
```

The tests use simulated headphones and need no Bluetooth.

## Publish after every edit

After every edit, commit it, then run the script below without asking. It tests and builds both apps, pushes `main`, and
uploads the APK and the Arch package as a new GitHub release. If a test fails it uploads nothing: fix that first.

```bash
./publish.sh "What changed"
```

Keep the repository private unless the user says otherwise.

## Rules

- Never send voice prompt language (`0322`), factory reset (`0305`) or reboot (`0316`). The first put a sibling model
  into a permanent restart loop.
- Never repeat a write. The headphones often act without confirming, so read the value back instead.
- Send equaliser curves only to a headset whose firmware names it a Space Pro.
- Never commit `android/personal.jks` or `android/keystore.properties`. Git ignores them; keep it so.
  Without them, an APK can't update an app already installed with that key.

## Status

Tested only on a Samsung Galaxy S24 FE and on CachyOS. Keep the README saying so.

The automated tests use simulated headphones. The commands are not yet confirmed on a real Space Pro, and the
vibration strength not yet felt on a phone. On Android, **Copy diagnostics** gives the last messages exchanged.

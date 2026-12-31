# Peats Fast

Quick controls for SoundPEATS Space Pro headphones, on Android and on Linux with KDE Plasma:
noise control, game and movie mode, two-device connection, equaliser, voice prompt volume and battery.
No account, no ads, no internet access.

| | |
|---|---|
| [**android/**](android) | Built for Android 8 and later, tested only on a Galaxy S24 FE. Material 3 Expressive, a Quick Settings tile, strong vibration. |
| [**linux/**](linux) | Built for Arch-based systems, tested only on CachyOS. A Kirigami window, a Plasma tray icon and a command line. |

![Android, light and dark](docs/android.png)

![Linux, Breeze and Breeze Dark](docs/linux.png)

## Download

The APK and the CachyOS/Arch package are under [Releases](https://github.com/Zeero59/peats-fast/releases/latest).
Install the package with `sudo pacman -U` and its file name.

## Good to know

- **Tested only on a Samsung Galaxy S24 FE (Android) and on CachyOS (Linux).** Other phones and other Linux systems are untested.
- **Use it at your own risk.** The author has tested it on their own Space Pro, but takes no responsibility for any damage,
  data loss or other problem it causes. It comes with no warranty; see sections 15 and 16 of the [licence](LICENSE).
- The automated tests use simulated headphones.
- Only one app on one device can control the headphones at a time. Close the SoundPEATS app, and Peats Fast on other
  devices, first. Peats Fast lets go about 20 seconds after you leave it.
- The official app sends its own saved equaliser when it connects, replacing the one set here. The headphones
  can't report their equaliser, so Peats Fast shows the last one it sent itself.
- Changing the voice prompt language is left out on purpose. A SoundPEATS T3 Pro, which has the same make of chip,
  got stuck in a restart loop after it.

## Credits and licence

The commands and the Space Pro's equaliser curves come from the notes and data of
[PairFree](https://github.com/Omega-Destroyer/PairFree) (GPL-3.0) and
[OpenPeats](https://github.com/Wasabules/OpenPeats) (MIT). The code here is new. Because the curve data is PairFree's,
this project is under the [GPL-3.0](LICENSE) too.

The Android app includes Google's [Google Sans Flex](https://github.com/googlefonts/googlesans-flex) font
([OFL](android/licenses/GoogleSansFlex-OFL.txt)) and Material Symbols icons (Apache 2.0).

Not affiliated with SoundPEATS.

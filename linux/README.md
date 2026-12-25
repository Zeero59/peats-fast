# Peats Fast for Linux

C++ and Qt 6 with KDE's Kirigami. It follows your Plasma colours, fonts and icons, and talks to the headphones through BlueZ.

## Install on CachyOS or Arch

```bash
sudo pacman -S --needed base-devel git
```

Then, in this folder:

```bash
cd arch && makepkg -si
```

It appears in the app launcher as **Peats Fast**. Pair the headphones in System Settings > Bluetooth first.
To remove it: `sudo pacman -R peats-fast`.

## Tray

Switch on **Keep in the system tray** in the window. The icon shows the current mode. Click it to open the window,
middle-click or scroll to change noise control, right-click for the menu.

## Command line and shortcuts

```bash
peats-fast anc cycle
```

Others: `anc on|transparency|off`, `game|movie|multipoint on|off|toggle`, `eq Rock`, `prompt-volume 40`, `status`.
`peats-fast --help` lists them all. Each reports what the headphones say afterwards, not just that it was sent.

For a keyboard shortcut, go to System Settings > Keyboard > Shortcuts > Add New > Application, choose Peats Fast, and set
**Next noise control mode**.

## Develop

```bash
cmake -B build && cmake --build build && ctest --test-dir build --output-on-failure
```

The tests run the real program and window against simulated headphones on a private message bus. They need
`cmake`, `python-dbus` and `python-gobject`, and never touch your Bluetooth.

#!/usr/bin/env python3
"""Stands in for BlueZ, with virtual Space Pro headphones behind it, and for Plasma's system tray.
Used only by virtual.sh.

FAKE=away: paired but not connected.  FAKE=refuse: the serial service can't be opened.
FAKE=stubborn: the headphones ignore changes.
"""
import os
import socket
import sys
import time

import dbus
import dbus.service
from dbus.mainloop.glib import DBusGMainLoop
from gi.repository import GLib

FAKE = os.environ.get("FAKE", "")
LOG = open(sys.argv[1], "a", buffering=1)
DEVICE = "/org/bluez/hci0/dev_11_22_33_44_55_66"
SETS = {0x0311: 0x0310, 0x030F: 0x030E, 0x0328: 0x0327, 0x0315: 0x0314, 0x0320: 0x0319}
values = {0x0310: 1, 0x030E: 0, 0x0327: 0, 0x0314: 1, 0x0319: 45}


class Headphones:
    def __init__(self, sock):
        self.sock, self.buf, self.start = sock, b"", time.monotonic()
        GLib.io_add_watch(sock.fileno(), GLib.IO_IN | GLib.IO_HUP, self.read)

    def read(self, *_):
        data = self.sock.recv(1024)
        if not data:
            LOG.write("closed\n")
            self.sock.close()
            return False
        self.buf += data
        while len(self.buf) >= 8 and len(self.buf) >= 8 + self.buf[3]:
            n = 8 + self.buf[3]
            frame, self.buf = self.buf[:n], self.buf[n:]
            self.got(frame)
        return True

    def got(self, f):
        command, payload = int.from_bytes(f[6:8], "big"), f[8:]
        if f[4:6] == b"\x00\x1d" or command in SETS:
            LOG.write(f[4:].hex() + "\n")
        if command in SETS:
            if FAKE != "stubborn":
                values[SETS[command]] = payload[0]
            return
        if time.monotonic() - self.start < 0.6:
            return  # Deaf at first, as real ones are.
        if command == 0x0309:
            self.say(command, b"ZKLXSPACEPRO_20250701_v1.0.17")
        elif command == 0x0306:
            self.say(command, b"\x00\x55")
        elif command == 0x0307:
            self.say(command, b"\x00\xff")
        elif command in values:
            self.say(command, bytes([0, values[command]]))

    def say(self, command, payload):
        self.sock.send(bytes([0xFF, 3, 0, len(payload), 0, 0x0A]) + (command | 0x8000).to_bytes(2, "big") + payload)


class Root(dbus.service.Object):
    @dbus.service.method("org.freedesktop.DBus.ObjectManager", out_signature="a{oa{sa{sv}}}")
    def GetManagedObjects(self):
        return {
            "/org/bluez/hci0": {"org.bluez.Adapter1": {"Powered": True}},
            DEVICE: {"org.bluez.Device1": {
                "Address": "11:22:33:44:55:66", "Name": "SOUNDPEATS Space Pro", "Paired": True, "Connected": FAKE != "away"}},
        }


class Manager(dbus.service.Object):
    profile = None

    @dbus.service.method("org.bluez.ProfileManager1", in_signature="osa{sv}", sender_keyword="sender")
    def RegisterProfile(self, path, uuid, options, sender=None):
        Manager.profile = (sender, path, uuid)


class Device(dbus.service.Object):
    @dbus.service.method("org.bluez.Device1", in_signature="s", async_callbacks=("ok", "fail"))
    def ConnectProfile(self, uuid, ok, fail):
        sender, path, registered = Manager.profile
        if FAKE == "refuse" or uuid != registered:
            return fail(dbus.DBusException("br-connection-profile-unavailable", name="org.bluez.Error.NotAvailable"))
        ours, theirs = socket.socketpair()
        self.headphones = Headphones(ours)
        profile = dbus.Interface(self.connection.get_object(sender, path, introspect=False), "org.bluez.Profile1")
        profile.NewConnection(dbus.ObjectPath(DEVICE), dbus.types.UnixFd(theirs.fileno()), dbus.Dictionary({}, signature="sv"),
                              signature="oha{sv}", reply_handler=lambda *_: (theirs.close(), ok()), error_handler=fail)


class TrayWatcher(dbus.service.Object):
    @dbus.service.method("org.kde.StatusNotifierWatcher", in_signature="s", sender_keyword="sender")
    def RegisterStatusNotifierItem(self, service, sender=None):
        LOG.write("tray " + (service if not service.startswith("/") else sender) + "\n")

    @dbus.service.method("org.freedesktop.DBus.Properties", in_signature="ss", out_signature="v")
    def Get(self, interface, name):
        return {"IsStatusNotifierHostRegistered": True, "ProtocolVersion": dbus.Int32(0)}[name]


DBusGMainLoop(set_as_default=True)
bus = dbus.SystemBus()
names = dbus.service.BusName("org.bluez", bus), dbus.service.BusName("org.kde.StatusNotifierWatcher", bus)
objects = Root(bus, "/"), Manager(bus, "/org/bluez"), Device(bus, DEVICE), TrayWatcher(bus, "/StatusNotifierWatcher")
LOG.write("ready\n")
GLib.MainLoop().run()

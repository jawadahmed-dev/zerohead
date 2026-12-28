#!/usr/bin/env python3
"""Stands in for a Linux desktop on a private D-Bus: notifications and a tray.

Writes what it gets to standard output, one line each. A line on standard input acts:
`click` clicks the newest notification, `tray` prints the tray menu, `press <words>` presses the
entry that starts with these words, `icon` clicks the tray icon, `needs` says whether the icon has
its amber mark. With `--no-tray` there is no tray.
"""

import sys

import dbus
import dbus.service
from dbus.mainloop.glib import DBusGMainLoop
from gi.repository import GLib

DBusGMainLoop(set_as_default=True)
bus = dbus.SessionBus()
WATCHER = "org.kde.StatusNotifierWatcher"
MENU = "com.canonical.dbusmenu"
items = []


def say(*words):
    print(*words, flush=True)


class Notifications(dbus.service.Object):
    NAME = "org.freedesktop.Notifications"
    count = 0

    @dbus.service.method(NAME, in_signature="susssasa{sv}i", out_signature="u")
    def Notify(self, app, replaces, icon, title, body, actions, hints, timeout):
        self.count += 1
        say(f"NOTICE {title} | {body}")
        return dbus.UInt32(self.count)

    @dbus.service.method(NAME, out_signature="as")
    def GetCapabilities(self):
        return ["actions", "body", "body-markup"]

    @dbus.service.method(NAME, out_signature="ssss")
    def GetServerInformation(self):
        return ("stand-in", "zerohead", "1", "1.2")

    @dbus.service.signal(NAME, signature="us")
    def ActionInvoked(self, number, action):
        pass

    @dbus.service.signal(NAME, signature="uu")
    def NotificationClosed(self, number, reason):
        pass


class Watcher(dbus.service.Object):
    @dbus.service.method(WATCHER, in_signature="s", sender_keyword="sender")
    def RegisterStatusNotifierItem(self, service, sender=None):
        place = (sender, service) if service.startswith("/") else (service, "/StatusNotifierItem")
        items.append(place)
        say("TRAY registered")

    @dbus.service.method(WATCHER, in_signature="s")
    def RegisterStatusNotifierHost(self, service):
        pass

    @dbus.service.method(dbus.PROPERTIES_IFACE, in_signature="ss", out_signature="v")
    def Get(self, interface, name):
        return self.GetAll(interface)[name]

    @dbus.service.method(dbus.PROPERTIES_IFACE, in_signature="s", out_signature="a{sv}")
    def GetAll(self, interface):
        return {
            "IsStatusNotifierHostRegistered": True,
            "ProtocolVersion": 0,
            "RegisteredStatusNotifierItems": dbus.Array([], signature="s"),
        }


def tray(interface):
    name, path = items[-1]
    item = bus.get_object(name, path)
    if interface != MENU:
        return dbus.Interface(item, interface)
    menu = dbus.Interface(item, dbus.PROPERTIES_IFACE).Get("org.kde.StatusNotifierItem", "Menu")
    return dbus.Interface(bus.get_object(name, menu), MENU)


def entries():
    _, (_, _, children) = tray(MENU).GetLayout(0, -1, dbus.Array([], signature="s"))
    for number, properties, _ in children:
        if properties.get("type") != "separator":
            yield int(number), str(properties.get("label", "")).replace("_", ""), properties


def act(line):
    word, _, rest = line.strip().partition(" ")
    if word == "click":
        notifications.ActionInvoked(notifications.count, "default")
        notifications.NotificationClosed(notifications.count, 2)
    elif word == "tray":
        for _, label, properties in entries():
            off = "" if properties.get("enabled", True) else " (off)"
            tick = {1: " [x]", 0: " [ ]"}.get(int(properties.get("toggle-state", -1)), "")
            say(f"MENU {label}{tick}{off}")
    elif word == "press":
        number = next(number for number, label, _ in entries() if label.startswith(rest))
        tray(MENU).Event(number, "clicked", dbus.String("", variant_level=1), dbus.UInt32(0))
        say(f"PRESSED {rest}")
    elif word == "icon":
        tray("org.kde.StatusNotifierItem").Activate(0, 0)
    elif word == "needs":
        pixmaps = tray(dbus.PROPERTIES_IFACE).Get("org.kde.StatusNotifierItem", "IconPixmap", byte_arrays=True)
        say("NEEDS", bytes([0xFF, 0xE9, 0xA4, 0x3E]) in bytes(pixmaps[0][2]))


def read(source, _):
    line = source.readline()
    if not line:
        loop.quit()
        return False
    try:
        act(line)
    except Exception as error:  # A test reads what went wrong here.
        say("ERROR", type(error).__name__, error)
    return True


names = [dbus.service.BusName("org.freedesktop.Notifications", bus)]
notifications = Notifications(bus, "/org/freedesktop/Notifications")
if "--no-tray" not in sys.argv:
    names.append(dbus.service.BusName(WATCHER, bus))
    watcher = Watcher(bus, "/StatusNotifierWatcher")
loop = GLib.MainLoop()
GLib.io_add_watch(sys.stdin, GLib.IO_IN | GLib.IO_HUP, read)
say("READY")
loop.run()

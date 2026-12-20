#!/usr/bin/env python3
"""MPRIS для Libra Music на ПК: медиаклавиши, плеер в панели Noctalia, playerctl.

Приложение (Java) запускает этот помощник и пишет ему в stdin строки JSON с состоянием плеера;
команды с панели и медиаклавиш помощник пишет в stdout строками JSON. D-Bus — GDBus из GLib (PyGObject):
типы свойств MPRIS (Metadata a{sv} и т. д.) передаются по протоколу. stdin закрылся — приложение
закончилось, помощник выходит сам.

  python3 mpris_bridge.py           — служить MPRIS
  python3 mpris_bridge.py --raise   — Libra Music уже открыта: поднять её окно (код 0), иначе код 1

Спецификация: specifications.freedesktop.org/mpris-spec.
"""
import json
import sys
import time

import gi

gi.require_version("Gio", "2.0")
from gi.repository import Gio, GLib  # noqa: E402

NAME = "org.mpris.MediaPlayer2.libra_music"
PATH = "/org/mpris/MediaPlayer2"
ROOT = "org.mpris.MediaPlayer2"
PLAYER = "org.mpris.MediaPlayer2.Player"

XML = """
<node>
  <interface name="org.mpris.MediaPlayer2">
    <method name="Raise"/>
    <method name="Quit"/>
    <property name="CanQuit" type="b" access="read"/>
    <property name="CanRaise" type="b" access="read"/>
    <property name="HasTrackList" type="b" access="read"/>
    <property name="Identity" type="s" access="read"/>
    <property name="DesktopEntry" type="s" access="read"/>
    <property name="SupportedUriSchemes" type="as" access="read"/>
    <property name="SupportedMimeTypes" type="as" access="read"/>
  </interface>
  <interface name="org.mpris.MediaPlayer2.Player">
    <method name="Next"/>
    <method name="Previous"/>
    <method name="Pause"/>
    <method name="PlayPause"/>
    <method name="Stop"/>
    <method name="Play"/>
    <method name="Seek"><arg direction="in" type="x" name="Offset"/></method>
    <method name="SetPosition">
      <arg direction="in" type="o" name="TrackId"/><arg direction="in" type="x" name="Position"/>
    </method>
    <method name="OpenUri"><arg direction="in" type="s" name="Uri"/></method>
    <signal name="Seeked"><arg type="x" name="Position"/></signal>
    <property name="PlaybackStatus" type="s" access="read"/>
    <property name="LoopStatus" type="s" access="readwrite"/>
    <property name="Rate" type="d" access="readwrite"/>
    <property name="Shuffle" type="b" access="readwrite"/>
    <property name="Metadata" type="a{sv}" access="read"/>
    <property name="Volume" type="d" access="readwrite"/>
    <property name="Position" type="x" access="read"/>
    <property name="MinimumRate" type="d" access="read"/>
    <property name="MaximumRate" type="d" access="read"/>
    <property name="CanGoNext" type="b" access="read"/>
    <property name="CanGoPrevious" type="b" access="read"/>
    <property name="CanPlay" type="b" access="read"/>
    <property name="CanPause" type="b" access="read"/>
    <property name="CanSeek" type="b" access="read"/>
    <property name="CanControl" type="b" access="read"/>
  </interface>
</node>
"""

ROOT_PROPS = {
    "CanQuit": GLib.Variant("b", True),
    "CanRaise": GLib.Variant("b", True),
    "HasTrackList": GLib.Variant("b", False),
    "Identity": GLib.Variant("s", "Libra Music"),
    "DesktopEntry": GLib.Variant("s", "libra-music"),
    "SupportedUriSchemes": GLib.Variant("as", []),
    "SupportedMimeTypes": GLib.Variant("as", []),
}

# состояние от приложения
state = {
    "status": "Stopped", "loop": "None", "shuffle": False, "volume": 1.0,
    "canNext": False, "canPrev": False, "has": False,
    "track": None,  # {id, title, artist, album, art, lengthUs}
    "posUs": 0, "posAt": time.monotonic(),
}
conn = None


def send(obj):
    sys.stdout.write(json.dumps(obj, ensure_ascii=False) + "\n")
    sys.stdout.flush()


def track_path(tid):
    if not tid:
        return "/org/mpris/MediaPlayer2/TrackList/NoTrack"
    return "/ru/libra/music/track/" + "".join(c if c.isalnum() or c == "_" else "_" for c in tid)


def metadata():
    t = state["track"]
    m = {"mpris:trackid": GLib.Variant("o", track_path(t["id"] if t else None))}
    if t:
        m["xesam:title"] = GLib.Variant("s", t.get("title", ""))
        m["xesam:artist"] = GLib.Variant("as", [t.get("artist") or "—"])
        m["xesam:album"] = GLib.Variant("s", t.get("album", ""))
        if t.get("albumArtist"):
            m["xesam:albumArtist"] = GLib.Variant("as", [t["albumArtist"]])
        if t.get("lengthUs", 0) > 0:
            m["mpris:length"] = GLib.Variant("x", int(t["lengthUs"]))
        if t.get("art"):
            m["mpris:artUrl"] = GLib.Variant("s", t["art"])
    return GLib.Variant("a{sv}", m)


def position():
    pos = state["posUs"]
    if state["status"] == "Playing":
        pos += int((time.monotonic() - state["posAt"]) * 1_000_000)
    return pos


def player_props():
    has = state["has"]
    return {
        "PlaybackStatus": GLib.Variant("s", state["status"]),
        "LoopStatus": GLib.Variant("s", state["loop"]),
        "Rate": GLib.Variant("d", 1.0),
        "Shuffle": GLib.Variant("b", state["shuffle"]),
        "Metadata": metadata(),
        "Volume": GLib.Variant("d", state["volume"]),
        "Position": GLib.Variant("x", position()),
        "MinimumRate": GLib.Variant("d", 1.0),
        "MaximumRate": GLib.Variant("d", 1.0),
        "CanGoNext": GLib.Variant("b", has and state["canNext"]),
        "CanGoPrevious": GLib.Variant("b", has),
        "CanPlay": GLib.Variant("b", has),
        "CanPause": GLib.Variant("b", has),
        "CanSeek": GLib.Variant("b", has),
        "CanControl": GLib.Variant("b", True),
    }


def on_call(_conn, _sender, _path, iface, method, params, invocation):
    args = params.unpack()
    if method == "Seek":
        send({"cmd": "Seek", "offsetUs": args[0]})
    elif method == "SetPosition":
        t = state["track"]
        if t and args[0] == track_path(t["id"]):
            send({"cmd": "SetPosition", "posUs": args[1]})
    elif method != "OpenUri":
        send({"cmd": method})
    invocation.return_value(None)


def on_get(_conn, _sender, _path, iface, prop):
    return (ROOT_PROPS if iface == ROOT else player_props()).get(prop)


def on_set(_conn, _sender, _path, _iface, prop, value):
    send({"cmd": "Set", "prop": prop, "value": value.unpack()})
    return True


def changed(names):
    if conn is None:
        return
    props = player_props()
    conn.emit_signal(None, PATH, "org.freedesktop.DBus.Properties", "PropertiesChanged",
                     GLib.Variant("(sa{sv}as)", (PLAYER, {n: props[n] for n in names}, [])))


def on_input(source, _cond):
    # GLib читает из канала сразу несколько строк: разобрать все, что уже в буфере, —
    # новый сигнал о данных для них не придёт
    while True:
        line = source.readline()
        if not line:  # приложение закрылось
            loop.quit()
            return False
        handle(line)
        if not source.get_buffer_condition() & GLib.IOCondition.IN:
            return True


def handle(line):
    try:
        msg = json.loads(line)
    except ValueError:
        return
    old = player_props()
    if "seekedUs" in msg:
        state["posUs"], state["posAt"] = int(msg["seekedUs"]), time.monotonic()
        if conn is not None:
            conn.emit_signal(None, PATH, PLAYER, "Seeked", GLib.Variant("(x)", (state["posUs"],)))
    if "state" in msg:
        state.update(msg["state"])
        if "posUs" in msg["state"]:
            state["posAt"] = time.monotonic()
    new = player_props()
    diff = [k for k in new if k != "Position" and new[k] != old[k]]
    if diff:
        changed(diff)


def raise_running():
    bus = Gio.bus_get_sync(Gio.BusType.SESSION)
    try:
        owned = bus.call_sync("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "NameHasOwner",
                              GLib.Variant("(s)", (NAME,)), GLib.VariantType("(b)"), 0, 2000, None).unpack()[0]
        if not owned:
            return 1
        bus.call_sync(NAME, PATH, ROOT, "Raise", None, None, 0, 2000, None)
        return 0
    except GLib.Error:
        return 1


def main():
    global conn, loop
    if "--raise" in sys.argv:
        sys.exit(raise_running())
    node = Gio.DBusNodeInfo.new_for_xml(XML)

    def acquired(c, _name):
        global conn
        conn = c

    def bus_ready(c, _name):
        for iface in node.interfaces:
            c.register_object(PATH, iface, on_call, on_get, on_set)

    Gio.bus_own_name(Gio.BusType.SESSION, NAME, Gio.BusNameOwnerFlags.NONE, bus_ready, acquired, None)
    stdin = GLib.IOChannel.unix_new(sys.stdin.fileno())
    stdin.set_encoding("utf-8")
    GLib.io_add_watch(stdin, GLib.IO_IN | GLib.IO_HUP, on_input)
    loop = GLib.MainLoop()
    loop.run()


loop = None
if __name__ == "__main__":
    main()

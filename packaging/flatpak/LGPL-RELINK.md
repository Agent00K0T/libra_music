# Using a modified gst1-java-core library

The Libra Linux Flatpak uses `gst1-java-core` 1.4.0, licensed under LGPL-3.0-only. The GPL-3.0 and LGPL-3.0 texts and third-party notices are included in the Flatpak under `/app/share/licenses/music.libra.Libra/`. Source code for this version, including the upstream build files and Maven source JAR, is provided in the accompanying `libra-linux-component-sources-test.tar`. See the exact upstream project at <https://github.com/gstreamer-java/gst1-java-core>.

To run the installed Flatpak with your own interface-compatible modified JAR, save `run-with-gst.sh` and run:

```sh
./run-with-gst.sh /absolute/path/to/your-gst1-java-core.jar
```

Close the running Libra instance first. The script starts a temporary writable copy of the installed app inside its Flatpak sandbox, replaces only the Java library in that copy, and removes the copy when it exits. The installed package stays unchanged. The temporary app uses the same Flatpak user data and settings as the installed app; back up important data before testing modified software. The replacement must have the same public interface and be compatible with the packaged Java and GStreamer runtime. This script does not check the origin or safety of the JAR.

The component source archive and these instructions do not cover every library shipped with the application or its separately installed GNOME runtime. See the release's full third-party inventory and the individual components' licenses.

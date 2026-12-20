# Experimental Libra Music package for Linux

This package is for testing: the license and cross-distribution checks are incomplete. The current build is for Linux x86-64. It uses Flatpak and the separately installed GNOME Platform 49; the first installation needs internet access.

Install Flatpak using your distribution's package manager. In a terminal, add Flathub for your user and install the downloaded package from its directory:

```sh
flatpak remote-add --user --if-not-exists flathub https://dl.flathub.org/repo/flathub.flatpakrepo
flatpak install --user --bundle ./libra-music-test.flatpak
```

Start Libra Music from the applications menu or run:

```sh
flatpak run music.libra.Libra
```

At first sign-in, enter your Libra server address and account. A server using an ordinarily trusted public HTTPS certificate needs no additional certificate installation.

## Updating and removal

A single `.flatpak` file does not automatically add an update repository for Libra. To update, download the new file from a trusted release, verify its published checksum, and run:

```sh
flatpak install --user --bundle --reinstall ./libra-music-test.flatpak
```

This preserves Flatpak's separate user-data directory. A test on Debian confirmed that a file in that directory survives reinstallation; keep backups of your own important data. User data is stored in `~/.var/app/music.libra.Libra/` and is not included in the application package.

To remove the application without separately deleting its user data:

```sh
flatpak uninstall --user music.libra.Libra
```

GNOME Platform and other shared components may be used by other applications. Check that they are no longer needed before removing them. See the [Flatpak documentation](https://docs.flatpak.org/en/latest/single-file-bundles.html).

## Licenses

Notices and license texts are included in the installed package under `/app/share/licenses/music.libra.Libra/`. The Linux client uses `gst1-java-core` under LGPL-3.0; its source and instructions for running with a modified compatible library are provided in the separate Linux component source archive. The separately installed GNOME Platform has its own notices.

Sources for the Skiko graphics library, Skia, their components and the GCC toolchain are provided in the separate test archive `libra-skiko-sources-experimental.tar.gz`. Its completeness for a final release is still being checked.

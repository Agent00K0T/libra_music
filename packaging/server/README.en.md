# Experimental Libra Music server setup

This setup is for testing only: license and cross-platform checks are incomplete. Do not use it to migrate an existing server or the only copy of a music library.

Requirements: Linux, Podman with podman-compose or Docker Compose. The experimental build produces `libra-core-test.tar` and `libra-server-setup-test.tar.gz`. After extracting the setup archive, run:

```sh
podman load -i /path/to/libra-core-test.tar
./packaging/server/setup.sh /absolute/path/to/data
podman compose --env-file /absolute/path/to/data/server.env -f packaging/server/compose.yaml up -d
./packaging/server/create-admin.sh <admin_name>
```

For Docker, replace `podman` with `docker` and run `export CONTAINER_ENGINE=docker` before using the scripts. The last command asks for the first administrator's username and password in the terminal. Create this account before exposing the service to the internet. Rerunning `setup.sh` never overwrites existing configuration.

Music and trash are stored in `storage/music` and `storage/trash` under the data directory. They must be on the same mounted filesystem. The `core` and `navidrome` directories contain databases and configuration; `upload` holds uploaded files. Back up these directories and the music independently before updates. They remain outside the containers.

## Backup and restore

These steps apply to an installation created from this archive. Stop all its containers, including Caddy, and ensure no other program changes the library: copying a running SQLite database can produce an incomplete backup. Run the commands from the extracted setup directory. Choose absolute paths for the data directory and a **new** backup file outside it, preferably on another drive with enough free space:

```sh
LIBRA_DATA_ROOT=/absolute/path/to/data
LIBRA_BACKUP_FILE=/absolute/path/to/libra-backup.tar.gz
podman compose --env-file "$LIBRA_DATA_ROOT/server.env" -f packaging/server/compose.yaml -f packaging/server/compose.https.yaml stop
```

If HTTPS has not been started, omit `-f packaging/server/compose.https.yaml`. Once the stop succeeds, create a new archive:

```sh
(umask 077; set -C; : > "$LIBRA_BACKUP_FILE") && \
  tar -C "$(dirname "$LIBRA_DATA_ROOT")" -czf "$LIBRA_BACKUP_FILE" "$(basename "$LIBRA_DATA_ROOT")"
```

The command must not replace an existing archive. If it fails, delete only the incomplete archive it created and retry before starting the server. A large library takes time and storage to copy. The archive contains music, databases, configuration and private HTTPS keys: restrict access and do not publish it. The Android signing key is stored separately and is not included.

After the backup, start HTTPS with `./packaging/server/start-https.sh "$LIBRA_DATA_ROOT/server.env"`: the script selects the right profile for the domain or IP. If HTTPS has not been configured, use the startup command at the beginning of this guide.

To restore, stop the containers, preserve the current data directory separately, and extract a trusted backup to the **same location**. Do not extract over an existing directory, as stale files may remain. For an unoccupied original path:

```sh
test ! -e "$LIBRA_DATA_ROOT" && test ! -L "$LIBRA_DATA_ROOT" && \
  tar -C "$(dirname "$LIBRA_DATA_ROOT")" -xzf "$LIBRA_BACKUP_FILE"
```

After restoring successfully, start the services and check login and music. The location matters because `server.env` contains absolute paths; update those paths before restoring elsewhere. This procedure was tested with one track in an isolated installation; periodically test restoration of your own backup.

For HTTPS, configure a public DNS name pointing at the server or a publicly reachable IP, then set `LIBRA_PUBLIC_DOMAIN` in `server.env` and run:

```sh
./packaging/server/start-https.sh /absolute/path/to/data/server.env
```

Caddy obtains and renews a Let's Encrypt certificate. For a public IP the script selects the short-lived profile automatically. Such certificates last approximately six days and require reliable automatic renewal. Private LAN IPs cannot receive publicly trusted certificates. Public certificate issuance has not yet been verified for this setup. External ports 80 and 443 must reach the server. Rootless Podman uses local ports 8080 and 8443 by default: forward external 80 → 8080 and 443 → 8443. Docker defaults to 80 and 443. Existing proxies or port conflicts require separate configuration. The backend ports are bound to loopback and should not be exposed directly.

Optional plugin packages can be installed into `core/plugins` and enabled by name with `LIBRA_SERVER_PLUGINS` (the Apple Music plugin is already in the image and enabled by default). Link downloads are enabled with `LIBRA_LINK_DOWNLOADS_ENABLED` and configured with the personal music-dl service address (`LIBRA_MUSICDL_URL`, `LIBRA_MUSICDL_TOKEN`). Recreate the container after configuration changes. Only install plugins you trust to run code on your server.

## Third-party licenses

License notices for the Rust dependencies are in `server/THIRD_PARTY_LICENSES.md` and `server/THIRD_PARTY_LICENSES.txt` in the extracted setup archive and in `/usr/share/doc/libra-server/` inside the image. The separate Rust-dependency and Debian source archives correspond to a specific image; they do not replace the audit of all bundled libraries. Separately downloaded Navidrome and Caddy have their own licenses.

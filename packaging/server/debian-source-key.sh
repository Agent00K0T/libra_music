#!/usr/bin/env bash
set -euo pipefail
engine=${CONTAINER_ENGINE:-podman}
image=${LIBRA_SERVER_IMAGE:-localhost/libra-core:test}
"$engine" run --rm --entrypoint dpkg-query "$image" -W -f='${source:Package}=${source:Version}\n' | LC_ALL=C sort -u | sha256sum | cut -d ' ' -f1

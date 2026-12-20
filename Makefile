.PHONY: build-server build-server-image package-server package-server-sources package-server-extra-sources sbom-server build-android build-android-signed build-linux build-skiko-no-dng check-linux-release-jdk build-linux-flatpak package-linux-sources build-all build-test-packages checksum-test-packages license-client check-client-notices check-androidx-source-notices check-rust-notices check-server-license-contents export-public-source prepare-release
.NOTPARALLEL: build-all build-test-packages build-linux-flatpak

CARGO ?= cargo

build-server:
	$(CARGO) build --release --locked --manifest-path server/Cargo.toml
	mkdir -p dist/server-public
	cp server/target/release/libra-server server/target/release/libra-apple-plugin dist/server-public/

build-server-image:
	./packaging/server/build-image.sh

package-server: build-server-image
	./packaging/server/save-image.sh

package-server-sources: package-server
	./packaging/server/package-debian-sources.sh

package-server-extra-sources: package-server
	./packaging/server/package-extra-sources.sh

check-server-license-contents: package-server
	./tools/check-server-license-contents.sh

sbom-server: check-rust-notices check-server-license-contents package-server
	syft scan docker-archive:dist/packages-test/libra-core-test.tar -o spdx-json=dist/packages-test/libra-core-test.spdx.json

build-android:
	cd client && ./gradlew :composeApp:assembleRelease

build-android-signed:
	./packaging/android/build-release.sh

build-linux:
	cd client && ./gradlew :composeApp:createDistributable

build-skiko-no-dng:
	./packaging/flatpak/build-skiko-no-dng.sh

check-linux-release-jdk:
	./packaging/flatpak/check-release-jdk.sh

build-linux-flatpak: check-linux-release-jdk build-linux license-client build-skiko-no-dng
	./packaging/flatpak/check-release-jdk.sh --built
	./packaging/flatpak/install-built-skiko.sh
	./tools/check-skiko-native.sh
	flatpak-builder --user --force-clean --repo=dist/flatpak/repo dist/flatpak/build packaging/flatpak/music.libra.Libra.yml
	./packaging/flatpak/check-built-skiko.sh dist/flatpak/build
	python3 tools/check-okhttp-psl.py desktop dist/flatpak/build
	flatpak build-bundle --runtime-repo=https://dl.flathub.org/repo/flathub.flatpakrepo dist/flatpak/repo dist/flatpak/libra-music-test.flatpak music.libra.Libra
	install -m 644 packaging/flatpak/README.md dist/flatpak/README.md
	install -m 644 packaging/flatpak/README.en.md dist/flatpak/README.en.md

package-linux-sources: build-linux-flatpak
	./packaging/flatpak/package-sources.sh
	./packaging/flatpak/package-skiko-experimental-sources.sh "$$(cat dist/skiko-no-dng-output/build-dir.txt)"

check-client-notices:
	./tools/check-client-notices.sh

check-androidx-source-notices:
	./tools/check-androidx-source-notices.py

license-client: check-client-notices check-androidx-source-notices
	cd client && ./gradlew --init-script ../tools/license-report.init.gradle :composeApp:generateLicenseReport

build-all: build-server build-android build-linux

# Предварительные пакеты: перед публикацией необходима проверка состава и лицензий.
build-test-packages: sbom-server package-server-sources package-server-extra-sources build-android-signed build-linux-flatpak package-linux-sources
	$(MAKE) checksum-test-packages

checksum-test-packages:
	mkdir -p dist/packages-test
	install -m 644 dist/flatpak/libra-music-test.flatpak dist/packages-test/libra-music-test.flatpak
	install -m 644 packaging/flatpak/README.md dist/packages-test/libra-linux-install-ru.md
	install -m 644 packaging/flatpak/README.en.md dist/packages-test/libra-linux-install-en.md
	./tools/checksum-test-packages.sh

export-public-source:
	./tools/export-public-source.sh

prepare-release:
	./tools/prepare-release.sh

check-rust-notices:
	./tools/check-rust-notices.sh

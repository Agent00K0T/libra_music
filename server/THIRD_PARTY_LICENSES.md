# Зависимости Rust-сервера

Ведомость создана из Cargo.lock и метаданных пакетов. Полные тексты лицензий — в `THIRD_PARTY_LICENSES.txt` (cargo-about; актуальность проверяется `tools/check-rust-notices.sh` в корне проекта).
Включены зависимости для всех платформ и тестов; не все входят в конкретную сборку.
Указания лицензий взяты из метаданных авторов, а не являются полной проверкой содержимого.
Перед распространением бинарного файла необходимо проверить условия, тексты и уведомления,
вложенный код, стандартную библиотеку Rust и состав конкретной сборки.

| Пакет | Версия | Лицензия по метаданным | Источник |
|---|---|---|---|
| adler2 | 2.0.1 | 0BSD OR MIT OR Apache-2.0 | [источник](https://github.com/oyvindln/adler2) |
| ahash | 0.8.16 | MIT OR Apache-2.0 | [источник](https://github.com/tkaitchuck/ahash) |
| aho-corasick | 1.1.5 | Unlicense OR MIT | [источник](https://github.com/BurntSushi/aho-corasick) |
| arbitrary | 1.5.0 | MIT OR Apache-2.0 | [источник](https://github.com/rust-fuzz/arbitrary/) |
| atomic-waker | 1.1.2 | Apache-2.0 OR MIT | [источник](https://github.com/smol-rs/atomic-waker) |
| autocfg | 1.5.1 | Apache-2.0 OR MIT | [источник](https://github.com/cuviper/autocfg) |
| axum | 0.8.9 | MIT | [источник](https://github.com/tokio-rs/axum) |
| axum-core | 0.5.6 | MIT | [источник](https://github.com/tokio-rs/axum) |
| base64 | 0.22.1 | MIT OR Apache-2.0 | [источник](https://github.com/marshallpierce/rust-base64) |
| base64 | 0.23.1 | MIT OR Apache-2.0 | [источник](https://github.com/marshallpierce/rust-base64) |
| bitflags | 2.13.2 | MIT OR Apache-2.0 | [источник](https://github.com/bitflags/bitflags) |
| block-buffer | 0.10.4 | MIT OR Apache-2.0 | [источник](https://github.com/RustCrypto/utils) |
| bumpalo | 3.20.4 | MIT OR Apache-2.0 | [источник](https://github.com/fitzgen/bumpalo) |
| bytemuck | 1.25.2 | Zlib OR Apache-2.0 OR MIT | [источник](https://github.com/Lokathor/bytemuck) |
| byteorder | 1.5.1 | Unlicense OR MIT | [источник](https://github.com/BurntSushi/byteorder) |
| byteorder-lite | 0.1.0 | Unlicense OR MIT | [источник](https://github.com/image-rs/byteorder-lite) |
| bytes | 1.12.2 | MIT | [источник](https://github.com/tokio-rs/bytes) |
| cc | 1.13.0 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/cc-rs) |
| cfg-if | 1.0.5 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/cfg-if) |
| cfg_aliases | 0.2.2 | MIT | [источник](https://github.com/katharostech/cfg_aliases) |
| chacha20 | 0.10.2 | MIT OR Apache-2.0 | [источник](https://github.com/RustCrypto/stream-ciphers) |
| chrono | 0.4.45 | MIT OR Apache-2.0 | [источник](https://github.com/chronotope/chrono) |
| chrono-tz | 0.10.4 | MIT OR Apache-2.0 | [источник](https://github.com/chronotope/chrono-tz) |
| color_quant | 1.1.0 | MIT | [источник](https://github.com/image-rs/color_quant.git) |
| core_detect | 1.0.0 | MIT/Apache-2.0 | [источник](https://github.com/thomcc/core_detect) |
| cpufeatures | 0.2.17 | MIT OR Apache-2.0 | [источник](https://github.com/RustCrypto/utils) |
| cpufeatures | 0.3.1 | MIT OR Apache-2.0 | [источник](https://github.com/RustCrypto/utils) |
| crc32fast | 1.5.6 | MIT OR Apache-2.0 | [источник](https://github.com/srijs/rust-crc32fast) |
| crossbeam-utils | 0.8.23 | MIT OR Apache-2.0 | [источник](https://github.com/crossbeam-rs/crossbeam) |
| crunchy | 0.2.4 | MIT | [источник](https://github.com/eira-fransham/crunchy) |
| crypto-common | 0.1.7 | MIT OR Apache-2.0 | [источник](https://github.com/RustCrypto/traits) |
| data-encoding | 2.11.1 | MIT | [источник](https://github.com/ia0/data-encoding) |
| derive_arbitrary | 1.5.0 | MIT OR Apache-2.0 | [источник](https://github.com/rust-fuzz/arbitrary) |
| digest | 0.10.7 | MIT OR Apache-2.0 | [источник](https://github.com/RustCrypto/traits) |
| displaydoc | 0.2.7 | MIT OR Apache-2.0 | [источник](https://github.com/yaahc/displaydoc) |
| encoding_rs | 0.8.44 | (Apache-2.0 OR MIT) AND BSD-3-Clause | [источник](https://github.com/hsivonen/encoding_rs) |
| equivalent | 1.0.3 | Apache-2.0 OR MIT | [источник](https://github.com/indexmap-rs/equivalent) |
| errno | 0.3.15 | MIT OR Apache-2.0 | [источник](https://github.com/lambda-fairy/rust-errno) |
| fallible-iterator | 0.3.0 | MIT/Apache-2.0 | [источник](https://github.com/sfackler/rust-fallible-iterator) |
| fallible-streaming-iterator | 0.1.9 | MIT/Apache-2.0 | [источник](https://github.com/sfackler/fallible-streaming-iterator) |
| fastrand | 2.5.0 | Apache-2.0 OR MIT | [источник](https://github.com/smol-rs/fastrand) |
| fax | 0.2.7 | MIT | [источник](https://github.com/pdf-rs/fax) |
| fdeflate | 0.3.7 | MIT OR Apache-2.0 | [источник](https://github.com/image-rs/fdeflate) |
| find-msvc-tools | 0.1.17 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/cc-rs) |
| flate2 | 1.1.11 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/flate2-rs) |
| foldhash | 0.2.0 | Zlib | [источник](https://github.com/orlp/foldhash) |
| form_urlencoded | 1.2.3 | MIT OR Apache-2.0 | [источник](https://github.com/servo/rust-url) |
| futures-channel | 0.3.34 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/futures-rs) |
| futures-core | 0.3.34 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/futures-rs) |
| futures-io | 0.3.34 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/futures-rs) |
| futures-macro | 0.3.34 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/futures-rs) |
| futures-sink | 0.3.34 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/futures-rs) |
| futures-task | 0.3.34 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/futures-rs) |
| futures-util | 0.3.34 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/futures-rs) |
| generic-array | 0.14.7 | MIT | [источник](https://github.com/fizyk20/generic-array.git) |
| getrandom | 0.2.17 | MIT OR Apache-2.0 | [источник](https://github.com/rust-random/getrandom) |
| getrandom | 0.4.4 | MIT OR Apache-2.0 | [источник](https://github.com/rust-random/getrandom) |
| gif | 0.14.2 | MIT OR Apache-2.0 | [источник](https://github.com/image-rs/image-gif) |
| half | 2.7.1 | MIT OR Apache-2.0 | [источник](https://github.com/VoidStarKat/half-rs) |
| hashbrown | 0.14.5 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/hashbrown) |
| hashbrown | 0.17.2 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/hashbrown) |
| hashlink | 0.9.1 | MIT OR Apache-2.0 | [источник](https://github.com/kyren/hashlink) |
| http | 1.6.0 | MIT OR Apache-2.0 | [источник](https://github.com/hyperium/http) |
| http-body | 1.1.0 | MIT | [источник](https://github.com/hyperium/http-body) |
| http-body-util | 0.1.5 | MIT | [источник](https://github.com/hyperium/http-body) |
| http-range-header | 0.4.2 | MIT | [источник](https://github.com/MarcusGrass/parse-range-headers) |
| httparse | 1.10.1 | MIT OR Apache-2.0 | [источник](https://github.com/seanmonstar/httparse) |
| httpdate | 1.0.3 | MIT OR Apache-2.0 | [источник](https://github.com/pyfisch/httpdate) |
| hyper | 1.13.1 | MIT | [источник](https://github.com/hyperium/hyper) |
| hyper-rustls | 0.27.10 | Apache-2.0 OR ISC OR MIT | [источник](https://github.com/rustls/hyper-rustls) |
| hyper-util | 0.1.21 | MIT | [источник](https://github.com/hyperium/hyper-util) |
| icu_casemap | 2.4.0 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| icu_casemap_data | 2.4.0 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| icu_collections | 2.4.0 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| icu_locale_core | 2.4.0 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| icu_normalizer | 2.4.0 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| icu_normalizer_data | 2.4.0 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| icu_properties | 2.4.0 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| icu_properties_data | 2.4.0 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| icu_provider | 2.4.0 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| idna | 1.1.0 | MIT OR Apache-2.0 | [источник](https://github.com/servo/rust-url/) |
| idna_adapter | 1.2.2 | Apache-2.0 OR MIT | [источник](https://github.com/hsivonen/idna_adapter) |
| image | 0.25.10 | MIT OR Apache-2.0 | [источник](https://github.com/image-rs/image) |
| image-webp | 0.2.5 | MIT OR Apache-2.0 | [источник](https://github.com/image-rs/image-webp) |
| indexmap | 2.14.2 | Apache-2.0 OR MIT | [источник](https://github.com/indexmap-rs/indexmap) |
| ipnet | 2.12.3 | MIT OR Apache-2.0 | [источник](https://github.com/krisprice/ipnet) |
| itoa | 1.0.19 | MIT OR Apache-2.0 | [источник](https://github.com/dtolnay/itoa) |
| js-sys | 0.3.107 | MIT OR Apache-2.0 | [источник](https://github.com/wasm-bindgen/wasm-bindgen/tree/master/crates/js-sys) |
| lazy_static | 1.5.1 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang-nursery/lazy-static.rs) |
| libc | 0.2.191 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/libc) |
| libsqlite3-sys | 0.30.1 | MIT | [источник](https://github.com/rusqlite/rusqlite) |
| linux-raw-sys | 0.12.1 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT | [источник](https://github.com/sunfishcode/linux-raw-sys) |
| litemap | 0.8.3 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| lofty | 0.25.5 | MIT OR Apache-2.0 | [источник](https://github.com/Serial-ATA/lofty-rs) |
| lofty_attr | 0.13.0 | MIT OR Apache-2.0 | [источник](https://github.com/Serial-ATA/lofty-rs) |
| log | 0.4.35 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/log) |
| lru-slab | 0.1.3 | MIT OR Apache-2.0 OR Zlib | [источник](https://github.com/Ralith/lru-slab) |
| matchers | 0.2.0 | MIT | [источник](https://github.com/hawkw/matchers) |
| matchit | 0.8.4 | MIT AND BSD-3-Clause | [источник](https://github.com/ibraheemdev/matchit) |
| md5 | 0.7.0 | Apache-2.0/MIT | [источник](https://github.com/stainless-steel/md5) |
| memchr | 2.8.4 | Unlicense OR MIT | [источник](https://github.com/BurntSushi/memchr) |
| mime | 0.3.18 | MIT OR Apache-2.0 | [источник](https://github.com/hyperium/mime) |
| mime_guess | 2.0.5 | MIT | [источник](https://github.com/abonander/mime_guess) |
| miniz_oxide | 0.8.9 | MIT OR Zlib OR Apache-2.0 | [источник](https://github.com/Frommi/miniz_oxide/tree/master/miniz_oxide) |
| miniz_oxide | 0.9.1 | MIT OR Zlib OR Apache-2.0 | [источник](https://github.com/Frommi/miniz_oxide/tree/master/miniz_oxide) |
| mio | 1.2.5 | MIT | [источник](https://github.com/tokio-rs/mio) |
| moxcms | 0.8.1 | BSD-3-Clause OR Apache-2.0 | [источник](https://github.com/awxkee/moxcms.git) |
| multer | 3.1.0 | MIT | [источник](https://github.com/rwf2/multer) |
| multiversion_no_op | 1.0.0 | Apache-2.0 OR MIT | [источник](https://github.com/hsivonen/multiversion_no_op) |
| nu-ansi-term | 0.50.3 | MIT | [источник](https://github.com/nushell/nu-ansi-term) |
| num-traits | 0.2.19 | MIT OR Apache-2.0 | [источник](https://github.com/rust-num/num-traits) |
| ogg_pager | 0.8.0 | MIT OR Apache-2.0 | [источник](https://github.com/Serial-ATA/lofty-rs) |
| once_cell | 1.21.4 | MIT OR Apache-2.0 | [источник](https://github.com/matklad/once_cell) |
| paste | 1.0.15 | MIT OR Apache-2.0 | [источник](https://github.com/dtolnay/paste) |
| percent-encoding | 2.3.2 | MIT OR Apache-2.0 | [источник](https://github.com/servo/rust-url/) |
| phf | 0.12.1 | MIT | [источник](https://github.com/rust-phf/rust-phf) |
| phf_shared | 0.12.1 | MIT | [источник](https://github.com/rust-phf/rust-phf) |
| pin-project-lite | 0.2.19 | Apache-2.0 OR MIT | [источник](https://github.com/taiki-e/pin-project-lite) |
| pkg-config | 0.3.34 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/pkg-config-rs) |
| png | 0.18.1 | MIT OR Apache-2.0 | [источник](https://github.com/image-rs/image-png) |
| potential_utf | 0.1.6 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| ppv-lite86 | 0.2.21 | MIT OR Apache-2.0 | [источник](https://github.com/cryptocorrosion/cryptocorrosion) |
| proc-macro2 | 1.0.107 | MIT OR Apache-2.0 | [источник](https://github.com/dtolnay/proc-macro2) |
| pxfm | 0.1.30 | BSD-3-Clause OR Apache-2.0 | [источник](https://github.com/awxkee/pxfm) |
| quick-error | 2.0.1 | MIT/Apache-2.0 | [источник](http://github.com/tailhook/quick-error) |
| quinn | 0.11.12 | MIT OR Apache-2.0 | [источник](https://github.com/quinn-rs/quinn) |
| quinn-proto | 0.11.19 | MIT OR Apache-2.0 | [источник](https://github.com/quinn-rs/quinn) |
| quinn-udp | 0.5.16 | MIT OR Apache-2.0 | [источник](https://github.com/quinn-rs/quinn) |
| quote | 1.0.47 | MIT OR Apache-2.0 | [источник](https://github.com/dtolnay/quote) |
| r-efi | 7.2.0 | MIT OR Apache-2.0 OR LGPL-2.1-or-later | [источник](https://github.com/r-efi/r-efi) |
| rand | 0.10.4 | MIT OR Apache-2.0 | [источник](https://github.com/rust-random/rand) |
| rand | 0.8.8 | MIT OR Apache-2.0 | [источник](https://github.com/rust-random/rand) |
| rand_chacha | 0.3.1 | MIT OR Apache-2.0 | [источник](https://github.com/rust-random/rand) |
| rand_core | 0.10.1 | MIT OR Apache-2.0 | [источник](https://github.com/rust-random/rand_core) |
| rand_core | 0.6.4 | MIT OR Apache-2.0 | [источник](https://github.com/rust-random/rand) |
| rand_pcg | 0.10.3 | MIT OR Apache-2.0 | [источник](https://github.com/rust-random/rngs) |
| regex | 1.13.2 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/regex) |
| regex-automata | 0.4.19 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/regex) |
| regex-syntax | 0.8.12 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/regex) |
| reqwest | 0.12.28 | MIT OR Apache-2.0 | [источник](https://github.com/seanmonstar/reqwest) |
| ring | 0.17.14 | Apache-2.0 AND ISC | [источник](https://github.com/briansmith/ring) |
| rune-ip | 0.1.0 | MIT | [источник](https://github.com/alexile/runes) |
| rusqlite | 0.32.1 | MIT | [источник](https://github.com/rusqlite/rusqlite) |
| rustc-hash | 2.1.4 | Apache-2.0 OR MIT | [источник](https://github.com/rust-lang/rustc-hash) |
| rustix | 1.1.6 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT | [источник](https://github.com/bytecodealliance/rustix) |
| rustls | 0.23.48 | Apache-2.0 OR ISC OR MIT | [источник](https://github.com/rustls/rustls) |
| rustls-pki-types | 1.16.0 | MIT OR Apache-2.0 | [источник](https://github.com/rustls/pki-types) |
| rustls-webpki | 0.103.17 | ISC | [источник](https://github.com/rustls/webpki) |
| rustversion | 1.0.23 | MIT OR Apache-2.0 | [источник](https://github.com/dtolnay/rustversion) |
| ryu | 1.0.23 | Apache-2.0 OR BSL-1.0 | [источник](https://github.com/dtolnay/ryu) |
| scopeguard | 1.2.0 | MIT OR Apache-2.0 | [источник](https://github.com/bluss/scopeguard) |
| serde | 1.0.229 | MIT OR Apache-2.0 | [источник](https://github.com/serde-rs/serde) |
| serde_core | 1.0.229 | MIT OR Apache-2.0 | [источник](https://github.com/serde-rs/serde) |
| serde_derive | 1.0.229 | MIT OR Apache-2.0 | [источник](https://github.com/serde-rs/serde) |
| serde_json | 1.0.157 | MIT OR Apache-2.0 | [источник](https://github.com/serde-rs/json) |
| serde_path_to_error | 0.1.20 | MIT OR Apache-2.0 | [источник](https://github.com/dtolnay/path-to-error) |
| serde_urlencoded | 0.7.1 | MIT/Apache-2.0 | [источник](https://github.com/nox/serde_urlencoded) |
| sha1 | 0.10.7 | MIT OR Apache-2.0 | [источник](https://github.com/RustCrypto/hashes) |
| sha2 | 0.10.9 | MIT OR Apache-2.0 | [источник](https://github.com/RustCrypto/hashes) |
| sharded-slab | 0.1.7 | MIT | [источник](https://github.com/hawkw/sharded-slab) |
| shlex | 2.0.1 | MIT OR Apache-2.0 | [источник](https://github.com/comex/rust-shlex) |
| signal-hook-registry | 1.4.9 | MIT OR Apache-2.0 | [источник](https://github.com/vorner/signal-hook) |
| simd-adler32 | 0.3.10 | MIT | [источник](https://github.com/mcountryman/simd-adler32) |
| simdutf8 | 0.1.5 | MIT OR Apache-2.0 | [источник](https://github.com/rusticstuff/simdutf8) |
| siphasher | 1.0.5 | MIT OR Apache-2.0 | [источник](https://github.com/jedisct1/rust-siphash) |
| slab | 0.4.12 | MIT | [источник](https://github.com/tokio-rs/slab) |
| smallvec | 1.16.6 | MIT OR Apache-2.0 | [источник](https://github.com/smallvec/smallvec) |
| socket2 | 0.6.5 | MIT OR Apache-2.0 | [источник](https://github.com/rust-lang/socket2) |
| spin | 0.9.9 | MIT | [источник](https://github.com/mvdnes/spin-rs.git) |
| stable_deref_trait | 1.2.1 | MIT OR Apache-2.0 | [источник](https://github.com/storyyeller/stable_deref_trait) |
| subtle | 2.6.1 | BSD-3-Clause | [источник](https://github.com/dalek-cryptography/subtle) |
| syn | 2.0.119 | MIT OR Apache-2.0 | [источник](https://github.com/dtolnay/syn) |
| syn | 3.0.10 | MIT OR Apache-2.0 | [источник](https://github.com/dtolnay/syn) |
| sync_wrapper | 1.0.3 | Apache-2.0 | [источник](https://github.com/Actyx/sync_wrapper) |
| synstructure | 0.14.0 | MIT | [источник](https://github.com/mystor/synstructure) |
| tempfile | 3.27.0 | MIT OR Apache-2.0 | [источник](https://github.com/Stebalien/tempfile) |
| thiserror | 2.0.21 | MIT OR Apache-2.0 | [источник](https://github.com/dtolnay/thiserror) |
| thiserror-impl | 2.0.21 | MIT OR Apache-2.0 | [источник](https://github.com/dtolnay/thiserror) |
| thread_local | 1.1.10 | MIT OR Apache-2.0 | [источник](https://github.com/Amanieu/thread_local-rs) |
| tiff | 0.11.3 | MIT | [источник](https://github.com/image-rs/image-tiff) |
| tinystr | 0.8.5 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| tinyvec | 1.13.3 | Zlib OR Apache-2.0 OR MIT | [источник](https://github.com/Lokathor/tinyvec) |
| tokio | 1.54.1 | MIT | [источник](https://github.com/tokio-rs/tokio) |
| tokio-macros | 2.7.2 | MIT | [источник](https://github.com/tokio-rs/tokio) |
| tokio-rustls | 0.26.6 | MIT OR Apache-2.0 | [источник](https://github.com/rustls/tokio-rustls) |
| tokio-util | 0.7.20 | MIT | [источник](https://github.com/tokio-rs/tokio) |
| tower | 0.5.3 | MIT | [источник](https://github.com/tower-rs/tower) |
| tower-http | 0.6.11 | MIT | [источник](https://github.com/tower-rs/tower-http) |
| tower-layer | 0.3.3 | MIT | [источник](https://github.com/tower-rs/tower) |
| tower-service | 0.3.3 | MIT | [источник](https://github.com/tower-rs/tower) |
| tracing | 0.1.44 | MIT | [источник](https://github.com/tokio-rs/tracing) |
| tracing-attributes | 0.1.31 | MIT | [источник](https://github.com/tokio-rs/tracing) |
| tracing-core | 0.1.36 | MIT | [источник](https://github.com/tokio-rs/tracing) |
| tracing-log | 0.2.0 | MIT | [источник](https://github.com/tokio-rs/tracing) |
| tracing-subscriber | 0.3.23 | MIT | [источник](https://github.com/tokio-rs/tracing) |
| try-lock | 0.2.5 | MIT | [источник](https://github.com/seanmonstar/try-lock) |
| typenum | 1.20.1 | MIT OR Apache-2.0 | [источник](https://github.com/paholg/typenum) |
| unicase | 2.10.0 | MIT OR Apache-2.0 | [источник](https://github.com/seanmonstar/unicase) |
| unicode-ident | 1.0.27 | (MIT OR Apache-2.0) AND Unicode-3.0 | [источник](https://github.com/dtolnay/unicode-ident) |
| unicode-normalization | 0.1.26 | (MIT OR Apache-2.0) AND Unicode-3.0 | [источник](https://github.com/unicode-rs/unicode-normalization) |
| untrusted | 0.9.0 | ISC | [источник](https://github.com/briansmith/untrusted) |
| url | 2.5.9 | MIT OR Apache-2.0 | [источник](https://github.com/servo/rust-url) |
| utf8_iter | 1.1.0 | Apache-2.0 OR MIT | [источник](https://github.com/hsivonen/utf8_iter) |
| utf_types | 1.0.0 | Apache-2.0 OR MIT | [источник](https://github.com/hsivonen/utf_types) |
| valuable | 0.1.1 | MIT | [источник](https://github.com/tokio-rs/valuable) |
| vcpkg | 0.2.15 | MIT/Apache-2.0 | [источник](https://github.com/mcgoo/vcpkg-rs) |
| version_check | 0.9.5 | MIT/Apache-2.0 | [источник](https://github.com/SergioBenitez/version_check) |
| want | 0.3.2 | MIT | [источник](https://github.com/seanmonstar/want) |
| wasi | 0.11.1+wasi-snapshot-preview1 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT | [источник](https://github.com/bytecodealliance/wasi) |
| wasm-bindgen | 0.2.130 | MIT OR Apache-2.0 | [источник](https://github.com/wasm-bindgen/wasm-bindgen) |
| wasm-bindgen-futures | 0.4.80 | MIT OR Apache-2.0 | [источник](https://github.com/wasm-bindgen/wasm-bindgen/tree/master/crates/futures) |
| wasm-bindgen-macro | 0.2.130 | MIT OR Apache-2.0 | [источник](https://github.com/wasm-bindgen/wasm-bindgen/tree/master/crates/macro) |
| wasm-bindgen-macro-support | 0.2.130 | MIT OR Apache-2.0 | [источник](https://github.com/wasm-bindgen/wasm-bindgen/tree/main/crates/macro-support) |
| wasm-bindgen-shared | 0.2.130 | MIT OR Apache-2.0 | [источник](https://github.com/wasm-bindgen/wasm-bindgen/tree/master/crates/shared) |
| wasm-streams | 0.4.2 | MIT OR Apache-2.0 | [источник](https://github.com/MattiasBuelens/wasm-streams/) |
| web-sys | 0.3.107 | MIT OR Apache-2.0 | [источник](https://github.com/wasm-bindgen/wasm-bindgen/tree/master/crates/web-sys) |
| web-time | 1.1.0 | MIT OR Apache-2.0 | [источник](https://github.com/daxpedda/web-time) |
| webpki-roots | 1.0.12 | CDLA-Permissive-2.0 | [источник](https://github.com/rustls/webpki-roots) |
| weezl | 0.1.12 | MIT OR Apache-2.0 | [источник](https://github.com/image-rs/weezl) |
| windows-link | 0.2.1 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| windows-sys | 0.52.0 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| windows-sys | 0.61.2 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| windows-targets | 0.52.6 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| windows_aarch64_gnullvm | 0.52.6 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| windows_aarch64_msvc | 0.52.6 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| windows_i686_gnu | 0.52.6 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| windows_i686_gnullvm | 0.52.6 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| windows_i686_msvc | 0.52.6 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| windows_x86_64_gnu | 0.52.6 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| windows_x86_64_gnullvm | 0.52.6 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| windows_x86_64_msvc | 0.52.6 | MIT OR Apache-2.0 | [источник](https://github.com/microsoft/windows-rs) |
| writeable | 0.6.4 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| yoke | 0.8.4 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| yoke-derive | 0.8.4 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| zerocopy | 0.8.66 | BSD-2-Clause OR Apache-2.0 OR MIT | [источник](https://github.com/google/zerocopy) |
| zerocopy-derive | 0.8.66 | BSD-2-Clause OR Apache-2.0 OR MIT | [источник](https://github.com/google/zerocopy) |
| zerofrom | 0.1.8 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| zerofrom-derive | 0.1.8 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| zeroize | 1.9.2 | Apache-2.0 OR MIT | [источник](https://github.com/RustCrypto/utils) |
| zerotrie | 0.2.5 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| zerovec | 0.11.9 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| zerovec-derive | 0.11.7 | Unicode-3.0 | [источник](https://github.com/unicode-org/icu4x) |
| zip | 2.6.1 | MIT | [источник](https://github.com/zip-rs/zip2.git) |
| zlib-rs | 0.6.9 | Zlib | [источник](https://github.com/trifectatechfoundation/zlib-rs) |
| zmij | 1.0.23 | MIT | [источник](https://github.com/dtolnay/zmij) |
| zune-core | 0.5.4 | MIT OR Apache-2.0 OR Zlib | [источник](https://github.com/etemesi254/zune-image) |
| zune-jpeg | 0.5.15 | MIT OR Apache-2.0 OR Zlib | [источник](https://github.com/etemesi254/zune-image/tree/dev/crates/zune-jpeg) |

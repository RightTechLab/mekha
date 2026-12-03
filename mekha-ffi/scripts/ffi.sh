#!/usr/bin/env bash
# mekha-ffi/scripts/ffi.sh: the one lever between the Rust crate (../rust) and the Kotlin module
# (../app/mekhaFfi). Adapted from mebit's mobile-signer-ffi/scripts/ffi.sh, minus Bluetooth.
#
# Usage: ffi.sh build | bindings | check | test | apk | clean
#   build     Build Rust for the host, iOS (device + simulator) and Android, regenerate and patch the
#             committed Kotlin bindings, write the git-ignored link def and host test libraries.
#   bindings  Regenerate the committed Kotlin bindings only, without iOS or Android builds.
#   check     Regenerate into a temp dir and diff against the committed bindings. Writes nothing.
#   test      build, cargo test, then Kotlin tests on the Android host JVM and an iOS simulator.
#   apk       Copy the built .so files into app/androidApp/jniLibs/<abi>/.
#   clean     Remove what build and apk wrote outside git.
# Exit: 0 ok, 1 failure, 2 usage or a missing tool.
set -euo pipefail

GOBLEY=0.3.7                  # built on uniffi_bindgen =0.29.4 (seen in its install log)
UNIFFI=0.29.4
NDK_VERSION=27.1.12297006     # r27b; cargo-ndk otherwise picks the newest installed NDK, an r29 beta on the author's machine
ABIS="arm64-v8a x86_64"
IOS_MIN=15.0                  # what Kotlin/Native 2.4.20 links test executables at (observed minos)
MODULE=mekhaFfi
NS=mekha_ffi          # UniFFI namespace = crate name = library file stem = cdylib_name in rust/uniffi.toml

FFI=$(cd "$(dirname "$0")/.." && pwd)
WS=$(cd "$FFI/.." && pwd)
APP=$FFI/app
MOD=$APP/$MODULE
case $(uname) in Darwin) DYLIB_EXT=dylib ;; *) DYLIB_EXT=so ;; esac
HOST_LIB=$WS/target/debug/lib$NS.$DYLIB_EXT
IOS_TARGET_DIR=$WS/target/ios-$IOS_MIN
ANDROID_TARGET_DIR=$WS/target/android-ndk-$NDK_VERSION
JNILIBS=$WS/target/jniLibs
TOOLS=$WS/target/tools
BINDGEN=$TOOLS/bin/gobley-uniffi-bindgen
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT

die() { echo "ffi.sh: $*" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1 || { echo "ffi.sh: $1 not found: $2" >&2; exit 2; }; }

usage() {
  awk 'NR > 1 { if (!/^#/) exit; print }' "$0" >&2
  exit 2
}

preflight() {
  need cargo "install Rust: https://rustup.rs"
  grep -qE "^uniffi = (\"=${UNIFFI//./\\.}\"|\{ *version = \"=${UNIFFI//./\\.}\"[^}]*\})$" "$FFI/rust/Cargo.toml" \
    || die "rust/Cargo.toml must pin uniffi to =$UNIFFI (gobley-uniffi-bindgen $GOBLEY is built on it); bump both together"
  grep -qxF 'platforms: [android, iosArm64, iosSimulatorArm64]' <(sed 's/^ *//' "$MOD/module.yaml") \
    || die "$MODULE/module.yaml platforms changed; this script builds Rust for exactly android, iosArm64, iosSimulatorArm64"
  awk '/^\[/ { exit } /^package_name *=/ { found = 1 } END { exit !found }' "$FFI/rust/uniffi.toml" \
    || die "rust/uniffi.toml: package_name must sit at the TOML root (Gobley ignores nested tables silently)"
  [ "$(sed -n 's/^cdylib_name *= *"\(.*\)"$/\1/p' "$FFI/rust/uniffi.toml")" = "$NS" ] \
    || die "rust/uniffi.toml: cdylib_name must be \"$NS\", the library file stem"
  # Doc comments become KDoc, and Kotlin block comments nest: a stray /* inside one swallows the rest of the file.
  if grep -rnE --include='*.rs' '^[[:space:]]*//[/!].*(/\*|\*/)' "$FFI/rust/src" >&2; then
    die "rust/src: a doc comment contains /* or */ (lines above); reword it"
  fi
  PKG=$(sed -n 's/^package_name *= *"\(.*\)"$/\1/p' "$FFI/rust/uniffi.toml")
  [ -n "$PKG" ] || die "rust/uniffi.toml: could not read package_name"
  PKG_DIR=${PKG//.//}
  guard_synced_values
  cargo install --list --root "$TOOLS" 2>/dev/null | grep -qxF "gobley-uniffi-bindgen v$GOBLEY:" \
    || cargo install gobley-uniffi-bindgen --version "$GOBLEY" --locked --root "$TOOLS"
  [ "$("$BINDGEN" --version)" = "gobley-uniffi-bindgen $GOBLEY" ] \
    || die "$BINDGEN is not gobley-uniffi-bindgen $GOBLEY"
}

guard_synced_values() {
  local aar jar
  need python3 "install Python 3 (macOS: xcode-select --install)"
  python3 -I "$FFI/scripts/test_patch_bindings.py" > "$TMP/patchtest.log" 2>&1 \
    || { cat "$TMP/patchtest.log" >&2; die "scripts/test_patch_bindings.py failed (output above): scripts/patch_bindings.py no longer patches exactly once or no longer fails closed"; }
  aar=$(sed -n 's/^ *- net\.java\.dev\.jna:jna:\([0-9.]*\)@aar$/\1/p' "$MOD/module.yaml")
  jar=$(sed -n 's/^ *- net\.java\.dev\.jna:jna:\([0-9.]*\)$/\1/p' "$MOD/module.yaml")
  [ -n "$aar" ] && [ "$aar" = "$jar" ] || die "$MODULE/module.yaml: the JNA AAR ('$aar') and JAR ('$jar') versions must be equal"
  jar=$(sed -n 's/^ *- net\.java\.dev\.jna:jna:\([0-9.]*\)$/\1/p' "$APP/shared/module.yaml")
  [ "$aar" = "$jar" ] || die "shared/module.yaml: the JNA JAR ('$jar') must equal the AAR in $MODULE/module.yaml ('$aar')"
}

build_host_cdylib() {
  (cd "$WS" && CARGO_TARGET_DIR=$WS/target cargo build -p mekha-ffi)
}

generate() {
  local gen=$TMP/gen d
  rm -rf "$gen" "$TMP/mirror"
  "$BINDGEN" --library "$HOST_LIB" --crate "$NS" --config "$FFI/rust/uniffi.toml" --out-dir "$gen" >/dev/null
  # Every Gobley trap (no --config, nested keys, kotlin_multiplatform or kotlin_targets
  # missing, wrong package) changes this file set.
  local expected="commonMain/kotlin/$PKG_DIR/$NS.common.kt
androidMain/kotlin/$PKG_DIR/$NS.android.kt
nativeMain/kotlin/$PKG_DIR/$NS.native.kt
nativeInterop/cinterop/headers/$NS/$NS.h"
  [ "$(cd "$gen" && find . -type f | sed 's|^\./||' | sort)" = "$(echo "$expected" | sort)" ] \
    || die "bindgen wrote an unexpected file set; check the root keys of rust/uniffi.toml. Got: $(cd "$gen" && find . -type f | tr '\n' ' ')"
  for d in "src/$PKG_DIR" "src@android/$PKG_DIR" "src@ios/$PKG_DIR" cinterop@ios/include; do mkdir -p "$TMP/mirror/$d"; done
  cp -R "$gen/commonMain/kotlin/$PKG_DIR/." "$TMP/mirror/src/$PKG_DIR/"
  cp -R "$gen/androidMain/kotlin/$PKG_DIR/." "$TMP/mirror/src@android/$PKG_DIR/"
  cp -R "$gen/nativeMain/kotlin/$PKG_DIR/." "$TMP/mirror/src@ios/$PKG_DIR/"
  cp "$gen/nativeInterop/cinterop/headers/$NS/$NS.h" "$TMP/mirror/cinterop@ios/include/"
  # Gobley 0.3.7 leaks an async call's Rust future when the caller is cancelled before the call starts, and
  # the object the future holds can then never drop. Exact text once per file, or stop (README, Pitfalls).
  python3 -I "$FFI/scripts/patch_bindings.py" "$TMP/mirror/src@android/$PKG_DIR/$NS.android.kt" "$TMP/mirror/src@ios/$PKG_DIR/$NS.native.kt" \
    || die "scripts/patch_bindings.py failed (reason above). If Gobley's uniffiRustCallAsync is no longer the 0.3.7 text, review the cancellation leak (README, Pitfalls), then update or delete the script"
  guard_no_stray_generated
}

require_rust_targets() {
  command -v rustup >/dev/null 2>&1 || return 0
  local triple installed
  installed=$(rustup target list --installed)
  for triple in "$@"; do
    echo "$installed" | grep -qx "$triple" || { echo "ffi.sh: rust target $triple missing: rustup target add $triple" >&2; exit 2; }
  done
}

# vtool -show-build rejects an archive; otool -l reads every member.
ios_minos_ok() {
  otool -l "$1" | awk -v max="$2" '
    function num(v,  p) { split(v, p, "."); return p[1]*10000 + p[2]*100 + p[3] }
    /cmd LC_BUILD_VERSION|cmd LC_VERSION_MIN_/ { want = 1; n++ }
    want && ($1 == "minos" || $1 == "version") { if (num($2) > num(max)) bad++; want = 0 }
    END { exit (!n || bad) ? 1 : 0 }'
}

ios() {
  need xcrun "install Xcode, then: xcode-select --install"
  local triple lib
  require_rust_targets aarch64-apple-ios aarch64-apple-ios-sim
  for triple in aarch64-apple-ios aarch64-apple-ios-sim; do
    # Without IPHONEOS_DEPLOYMENT_TARGET the SDK default (27.0 here) lands in secp256k1-sys's C objects and
    # the 15.0 link warns once per object (observed). Rust objects from the shipped std are at 14.0.
    (cd "$WS" && CARGO_TARGET_DIR=$IOS_TARGET_DIR IPHONEOS_DEPLOYMENT_TARGET=$IOS_MIN \
      cargo build --release --target "$triple" -p mekha-ffi)
    lib=$IOS_TARGET_DIR/$triple/release/lib$NS.a
    ios_minos_ok "$lib" "$IOS_MIN" || die "$triple: $lib has no objects, or one targets iOS above $IOS_MIN"
  done
}

write_link_def() {
  # cinterop runs with the Kotlin/Native install dir as its cwd and expands no variables, so libraryPaths
  # must be absolute (observed). Hence generated per machine and git-ignored.
  local dev=$IOS_TARGET_DIR/aarch64-apple-ios/release sim=$IOS_TARGET_DIR/aarch64-apple-ios-sim/release
  local def=$MOD/cinterop@ios/${NS}_link.def
  # The Toolchain rebuilds the cinterop klib when the def's mtime changes, not when the .a changes (observed),
  # so a stale klib would silently test old Rust. The hash line changes the text whenever a library changes.
  cat > "$def.new" <<EOF
# rust-libs-sha256 = $(cat "$dev/lib$NS.a" "$sim/lib$NS.a" | shasum -a 256 | cut -d' ' -f1)
package = $NS.link
staticLibraries.ios_arm64 = lib$NS.a
libraryPaths.ios_arm64 = $dev
staticLibraries.ios_simulator_arm64 = lib$NS.a
libraryPaths.ios_simulator_arm64 = $sim
EOF
  # Rewriting an identical def costs a rebuild too (new mtime, observed), so replace it only when the text changed.
  if cmp -s "$def.new" "$def"; then rm "$def.new"; else mv "$def.new" "$def"; fi
}

elf_load_aligned_16k() {
  "$1" -lW "$2" | awk '$1 == "LOAD" { n++; if ($NF != "0x4000") bad++ } END { exit (!n || bad) ? 1 : 0 }'
}

android() {
  command -v cargo-ndk >/dev/null 2>&1 || { echo "ffi.sh: cargo-ndk not found: cargo install cargo-ndk" >&2; exit 2; }
  require_rust_targets aarch64-linux-android x86_64-linux-android
  local sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}} abi
  local ndk=$sdk/ndk/$NDK_VERSION
  grep -qx "Pkg.Revision = $NDK_VERSION" "$ndk/source.properties" 2>/dev/null \
    || { echo "ffi.sh: NDK $NDK_VERSION not found under $sdk: sdkmanager --install 'ndk;$NDK_VERSION' (set ANDROID_HOME if the SDK is elsewhere)" >&2; exit 2; }
  local targets=(); for abi in $ABIS; do targets+=(-t "$abi"); done
  # ANDROID_NDK_HOME must be non-empty and valid: cargo-ndk fails on an empty one, which some login shells export (observed).
  (cd "$WS" && env -u NDK_HOME -u ANDROID_NDK_ROOT ANDROID_NDK_HOME="$ndk" CARGO_TARGET_DIR="$ANDROID_TARGET_DIR" \
    cargo ndk -v "${targets[@]}" -o "$JNILIBS" build --release -p mekha-ffi) > "$TMP/cargo-ndk.log" 2>&1 \
    || { tail -20 "$TMP/cargo-ndk.log" >&2; die "cargo ndk failed"; }
  grep -q "Detected NDK v$NDK_VERSION " "$TMP/cargo-ndk.log" \
    || die "cargo-ndk did not pick NDK $NDK_VERSION: $(grep Detected "$TMP/cargo-ndk.log" || echo 'no Detected line')"
  # 16 KB alignment comes from cargo-ndk's linker wrapper: plain cargo with the same NDK links at 0x1000 (observed).
  local readelf; readelf=$(echo "$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-readelf)
  [ -x "$readelf" ] || die "llvm-readelf missing in NDK $NDK_VERSION"
  for abi in $ABIS; do
    elf_load_aligned_16k "$readelf" "$JNILIBS/$abi/lib$NS.so" \
      || die "$abi: a LOAD segment is not 16 KB aligned (0x4000); 16 KB page-size devices cannot load it"
  done
}

host_test_lib() {
  # JNA finds the library by the generated name on the classpath under <os>-<arch>/, so the host-JVM test needs
  # no path, property or env var (observed). Copy only on change: a new mtime can trigger a rebuild.
  # shared gets its own copy, because a module's test resources reach only that module's tests (observed).
  local arch m dest; case $(uname -m) in arm64) arch=darwin-aarch64 ;; *) arch=darwin-x86-64 ;; esac
  for m in "$MOD" "$APP/shared"; do
    dest=$m/testResources@android/$arch
    mkdir -p "$dest"
    cmp -s "$HOST_LIB" "$dest/lib$NS.dylib" || cp "$HOST_LIB" "$dest/"
  done
}

generated_files() { echo "src/$PKG_DIR/$NS.common.kt src@android/$PKG_DIR/$NS.android.kt src@ios/$PKG_DIR/$NS.native.kt cinterop@ios/include/$NS.h"; }

sync_generated() {
  local f
  for f in $(generated_files); do
    cmp -s "$TMP/mirror/$f" "$MOD/$f" || { mkdir -p "$(dirname "$MOD/$f")"; cp "$TMP/mirror/$f" "$MOD/$f"; }
  done
  DIRTY=
  for f in $(generated_files); do DIRTY="$DIRTY$(git -C "$FFI" status --porcelain -- "app/$MODULE/$f" 2>/dev/null || true)"; done
  [ -z "$DIRTY" ] || echo "ffi.sh: bindings differ from git; commit app/$MODULE/src*, cinterop@ios/include with the Rust change"
}

# A leftover named like a generated file (after a rename or a bad merge) redeclares its objects, and the
# Kotlin build then fails far from the cause. Files with other names are left alone.
guard_no_stray_generated() {
  local d f rel stray=
  for d in "src/$PKG_DIR" "src@android/$PKG_DIR" "src@ios/$PKG_DIR" cinterop@ios/include; do
    for f in "$MOD/$d/$NS".*; do
      [ -e "$f" ] || continue
      rel=${f#"$MOD"/}
      case " $(generated_files) " in *" $rel "*) ;; *) stray="$stray $rel" ;; esac
    done
  done
  [ -z "$stray" ] || die "not written by the bindgen but named like its output:$stray (delete or rename them)"
}

cmd_build() {
  [ "$(uname)" = Darwin ] || die "build needs macOS: the iOS libraries need Xcode"
  case $WS in *' '*) die "the iOS link def is space-separated; move the checkout to a path without spaces: $WS" ;; esac
  preflight; build_host_cdylib; generate
  # Everything that depends on the new Rust switches over only after every native build has passed, so a
  # missing NDK leaves the committed bindings and the iOS link def as they were.
  ios; android; host_test_lib
  write_link_def
  sync_generated
  refresh_apk_libs
}

cmd_bindings() {
  preflight; build_host_cdylib; generate
  sync_generated
  # The host library was just rebuilt, and an Android host test loads its copy: leaving it old would fail the
  # checksum after any doc-comment edit. The iOS and Android libraries are what stays stale.
  if [ "$(uname)" = Darwin ]; then host_test_lib; fi
  echo "ffi.sh bindings: the Kotlin and the header are synced. The iOS and Android libraries were not rebuilt: run build before any Kotlin test of a changed export or doc comment."
}

cmd_check() {
  preflight; build_host_cdylib; generate
  local f drift=0
  for f in $(generated_files); do
    diff -u "$MOD/$f" "$TMP/mirror/$f" || drift=1
  done
  [ $drift = 0 ] || die "committed bindings are stale: run scripts/ffi.sh build and commit the result"
  echo "ffi.sh check: committed bindings match rust/src"
}

booted_simulators() { xcrun simctl list devices booted | grep -Eo '[0-9A-F]{8}-([0-9A-F]{4}-){3}[0-9A-F]{12}' || true; }

# Shuts down the booted simulators that are not in $1 (one UDID per line), that is the ones booted since $1 was taken.
shutdown_simulators_not_in() {
  local u
  for u in $(booted_simulators); do
    grep -qx "$u" <<<"$1" || { xcrun simctl shutdown "$u" && echo "ffi.sh: shut down leftover simulator $u"; }
  done
}

cmd_test() {
  [ "$(uname)" = Darwin ] || die "test needs macOS: the iOS simulator and libraries need Xcode"
  need xcrun "install Xcode, then: xcode-select --install"
  if xcrun simctl list devices booted | grep -q '(Booted)'; then
    die "a simulator is already booted; shut it down first (the Toolchain boots and shuts down its own)"
  fi
  cmd_build
  (cd "$WS" && CARGO_TARGET_DIR=$WS/target cargo test -p mekha-ffi)
  cd "$APP"
  ./kotlin build -m "$MODULE" -p iosArm64
  ./kotlin test -m "$MODULE" -p android
  local rc=0 before
  before=$(booted_simulators)
  ./kotlin test -m "$MODULE" -p iosSimulatorArm64 || rc=$?
  if [ $rc != 0 ]; then
    # A failing Toolchain test run leaves its simulator booted. A passing one shuts it down (both observed).
    shutdown_simulators_not_in "$before"
    die "iosSimulatorArm64 tests failed"
  fi
  [ -z "$DIRTY" ] || echo "ffi.sh test: the generated bindings differ from git, so green here does not mean the committed ones were fresh. Commit them."
  cat <<EOF
ffi.sh test: all green. What ran:
  at runtime   cargo test -p mekha-ffi
  at runtime   android: generated JNA code against the HOST library on the JVM (not the cross-built .so, not ART)
  at runtime   iosSimulatorArm64: the .a embedded in the cinterop klib, on a simulator
  build only   iosArm64 (no device here)
  build only   the arm64-v8a and x86_64 .so files: built and checked for 16 KB alignment, never loaded
EOF
}

# No checksum covers a function body, so an APK that kept an older .so would run old Rust without any error.
# Only a copy this script made (apk makes the first) is refreshed. Other files in jniLibs are not ours to touch.
refresh_apk_libs() {
  local abi dest
  for abi in $ABIS; do
    dest=$APP/androidApp/jniLibs/$abi/lib$NS.so
    if [ -f "$dest" ] && ! cmp -s "$JNILIBS/$abi/lib$NS.so" "$dest"; then cp "$JNILIBS/$abi/lib$NS.so" "$dest"; forget_packaged_apks; fi
  done
}

# The Toolchain does not count androidApp/jniLibs as an input. After a library there changes, the next build copies
# the APK it packaged before, old library included. Deleting the packaging task's folder makes it package again.
forget_packaged_apks() { rm -rf "$APP"/build/tasks/_androidApp_buildAndroid*; }

cmd_apk() {
  [ "$(uname)" = Darwin ] || die "apk needs macOS"
  local abi
  for abi in $ABIS; do
    [ -f "$JNILIBS/$abi/lib$NS.so" ] || die "$JNILIBS/$abi/lib$NS.so missing: run scripts/ffi.sh build first"
  done
  for abi in $ABIS; do
    mkdir -p "$APP/androidApp/jniLibs/$abi"
    cp "$JNILIBS/$abi/lib$NS.so" "$APP/androidApp/jniLibs/$abi/"
  done
  forget_packaged_apks
  cat <<EOF
ffi.sh apk: copied $ABIS into app/androidApp/jniLibs (git-ignored). Any androidApp build now packages them.
  Only these ABIs have the library. The Toolchain can warn "Incomplete native libraries" for the others
  (armeabi-v7a, x86, ...). To silence it, list the ABIs in settings.android.abiFilters of androidApp/module.yaml
  yourself; this script never edits that file.
EOF
}

cmd_clean() {
  local abi
  rm -f "$MOD/cinterop@ios/${NS}_link.def"
  rm -rf "${MOD:?}/testResources@android" "${APP:?}/shared/testResources@android" "${IOS_TARGET_DIR:?}" "${ANDROID_TARGET_DIR:?}" "${JNILIBS:?}"
  for abi in $ABIS; do
    rm -f "$APP/androidApp/jniLibs/$abi/lib$NS.so"
    rmdir "$APP/androidApp/jniLibs/$abi" 2>/dev/null || true
  done
  rmdir "$APP/androidApp/jniLibs" 2>/dev/null || true
  forget_packaged_apks
  echo "ffi.sh clean: removed the link def, the host library copies, target/ios-$IOS_MIN, target/android-ndk-$NDK_VERSION, target/jniLibs, the jniLibs copies and the packaged APK"
}

case ${1:-} in
  build) cmd_build ;;
  bindings) cmd_bindings ;;
  check) cmd_check ;;
  test) cmd_test ;;
  apk) cmd_apk ;;
  clean) cmd_clean ;;
  *) usage ;;
esac

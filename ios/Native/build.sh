#!/usr/bin/env bash
# Builds the library behind DeviceLink: the part that talks to iOS over its developer services.
#
#   ios/Native/build.sh          the static library for an iPhone (needs macOS with Xcode)
#   ios/Native/build.sh --test   its tests on this computer (Linux or macOS)
#
# The sources come from PallavAg/mobile-dive at one fixed commit; git checks their content by that commit's hash.
# This project adds the two *_extra.rs files. Credits and licences: docs/THIRD_PARTY.md
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
out=${NATIVE_OUT:-$here/build}
rust=1.95.0
commit=761c0b750521b134b60283cdeb2059842e9780c5
origin=https://github.com/PallavAg/mobile-dive.git

source=$out/mobile-dive
if [ "$(git -C "$source" rev-parse HEAD 2>/dev/null || true)" != "$commit" ]; then
    rm -rf "$source"
    git init -q "$source"
    git -C "$source" config core.autocrlf false
    git -C "$source" fetch -q --depth 1 "$origin" "$commit"
    git -C "$source" checkout -q FETCH_HEAD
    test "$(git -C "$source" rev-parse HEAD)" = "$commit"
fi

# Upstream keeps the pieces apart and joins them before each build. The same steps, in one place.
stage=$out/stage
rm -rf "$stage"
cp -R "$source/iOS/Vendor" "$stage"
crate=$stage/RoamRun/RoamRunDevice
rm -f "$crate/rust-toolchain.toml"
perl -0pi -e 's/^\[dependencies\]\n/[dependencies]\nictl-ax = { path = "..\/..\/Context" }\nsha2 = "0.10"\n/m or die "dependencies";
    s/(^idevice = \{ version.*?features = \[)/$1"cryptexd", "mobile_image_mounter", /m or die "idevice"' "$crate/Cargo.toml"
cp "$stage/Context/DiveFlight.lock" "$crate/Cargo.lock"
for part in Names Context Screen Pair Image Reach; do
    cp "$source/iOS/Native/$part.rs" "$crate/src/$part.rs"
    printf '\n#[path="%s.rs"] mod flight_%s;\n' "$part" "$(echo "$part" | tr '[:upper:]' '[:lower:]')" >>"$crate/src/lib.rs"
done
cat "$here/context_extra.rs" >>"$crate/src/Context.rs"
cat "$here/names_extra.rs" >>"$crate/src/Names.rs"
# Upstream asks iOS for 8 attributes of each element. The agent also needs what a switch or a field says.
perl -0pi -e 's/pub const WALK: \[i64; 8\] = \[/pub const WALK: [i64; 12] = [\n        ENABLED as i64, SELECTED as i64, PLACEHOLDER as i64, VALUE as i64,/ or die "WALK"' "$stage/Context/src/tree.rs"

export CARGO_TARGET_DIR=$out/target
cd "$crate"
if [ "${1:-}" = "--test" ]; then
    export FLIGHT_SCRATCH=$out/scratch
    mkdir -p "$FLIGHT_SCRATCH"
    # One upstream test compares macOS error numbers; one needs Apple's developer image.
    skip=()
    if [ "$(uname)" != Darwin ]; then skip=(--skip error_kinds_keep_their_meaning); fi
    cargo test --locked --lib -- ${skip[@]+"${skip[@]}"}   # the bash of macOS trips over an empty list
    exit
fi

target=aarch64-apple-ios
if command -v rustup >/dev/null; then rustup toolchain install "$rust" --profile minimal --target "$target" >/dev/null; export RUSTUP_TOOLCHAIN=$rust; fi
IPHONEOS_DEPLOYMENT_TARGET=27.0 cargo build --locked --release --lib --target "$target"
mkdir -p "$out/lib"
cp "$CARGO_TARGET_DIR/$target/release/libroamrun_device.a" "$out/lib/libphonelink.a"
ls -l "$out/lib/libphonelink.a"

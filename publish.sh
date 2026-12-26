#!/usr/bin/env bash
# Tests and builds both apps, pushes main, and uploads the APK and the Arch package as a new GitHub release.
# Commit first. Usage: ./publish.sh ["What changed"]
set -euo pipefail
cd "$(dirname "$0")"

[ "$(git branch --show-current)" = main ] || { echo "Switch to main first."; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "Commit your changes first."; exit 1; }
# Without the key the APK would be signed with a debug key, and couldn't update the installed app.
[ -f android/keystore.properties ] || { echo "android/keystore.properties is missing."; exit 1; }

version=$(sed -n 's/^pkgver=//p' linux/arch/PKGBUILD)
build=$(git rev-list --count HEAD)
commit=$(git rev-parse HEAD)
tag=v$version-build.$build
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT

linux() {
    export CMAKE_BUILD_PARALLEL_LEVEL=3
    (cd linux/arch && PKGDEST=$out makepkg -f)
    ctest --test-dir linux/arch/src/build --output-on-failure --no-tests=error -j2
}
android() { (cd android && ./gradlew testDebugUnitTest assembleRelease --console=plain); }

echo "Testing and building $tag…"
linux >"$out/linux.log" 2>&1 & linux_job=$!
android >"$out/android.log" 2>&1 & android_job=$!
ok=1
wait $linux_job || { ok=0; echo "Linux failed:"; tail -40 "$out/linux.log"; }
wait $android_job || { ok=0; echo "Android failed:"; tail -40 "$out/android.log"; }
[ $ok = 1 ] || exit 1
[ "$(git rev-parse HEAD)" = "$commit" ] && [ -z "$(git status --porcelain)" ] || { echo "The code changed during the build. Run this again."; exit 1; }

apk=$out/PeatsFast-$version-build.$build.apk
cp android/app/build/outputs/apk/release/app-release.apk "$apk"
git push origin main
# Only these two files. The signing key never leaves this computer.
gh release create "$tag" "$apk" "$out"/peats-fast-"$version"-*-x86_64.pkg.tar.zst \
    --target "$commit" --title "Peats Fast $version, build $build" --notes "${1:-$(git log -1 --format=%B | sed '/^Co-Authored-By:/d')}"

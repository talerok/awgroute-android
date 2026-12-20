#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
tv="$(cd "$root/../awgroute-androidtv" && pwd)"
mkdir -p "$root/.build"
stage="$(mktemp -d "$root/.build/tv-export.XXXXXXXX")"
trap 'rm -rf -- "$stage"' EXIT
export COPYFILE_DISABLE=1

# Only ship sources and wrapper files. Never copy a Gradle project wholesale.
copy_sources() {
    local source="$1" destination="$2"
    shift 2
    mkdir -p "$destination"
    tar -C "$source" --exclude='.DS_Store' --exclude='*.conf' --exclude='*.pass' \
        --exclude='*.p12' --exclude='*.jks' --exclude='*.keystore' -cf - "$@" |
        tar -C "$destination" -xf -
}

copy_sources "$tv" "$stage/project" \
    .gitignore README.md docs/rules.png docs/tunnel.png \
    build.gradle.kts settings.gradle.kts gradle.properties gradle/wrapper gradlew gradlew.bat \
    app/build.gradle.kts app/proguard-rules.pro app/src ui/build.gradle.kts ui/src
copy_sources "$root" "$stage/project/shared" \
    domain/src domain/build.gradle.kts core/src core/build.gradle.kts \
    presentation/src presentation/build.gradle.kts runtime/src runtime/build.gradle.kts \
    backend/build.sh backend/transport/health.go backend/main.go backend/status.go backend/status_test.go backend/bootstrap.go backend/platform.go backend/jni.c

tar -C "$stage/project" -czf "$stage/source.tar.gz" .
mv "$stage/source.tar.gz" "$tv/AwgRoute-TV-source.tar.gz"
echo "$tv/AwgRoute-TV-source.tar.gz"

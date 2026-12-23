#!/usr/bin/env bash
# Gradle мода с кэшем внутри проекта: на системный диск ничего не пишется.
# tools/gradle.sh runGameTest
source "$(dirname "${BASH_SOURCE[0]}")/env.sh"
export GRADLE_USER_HOME=$engine_native/.cache/gradle
cd "$engine_root/mod" && ./gradlew --offline --console=plain "$@"

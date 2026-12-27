#!/usr/bin/env bash
# Gradle мода с кэшем внутри проекта: на системный диск ничего не пишется.
# tools/gradle.sh runGameTest
#   ONLINE=1           с сетью: один раз, когда сменилась версия зависимости
#   WITH=sodium,iris   игра запускается вместе с этими модами: так же и через shot.sh, scenes.sh, part.sh, all.sh
#   PACK=probe         и с этим шейдер-паком: наш пробный или скачанный в .cache/packs; с настройками — PACK=probe:VIEW=1
#   FLEET=false        с Sodium конструкции рисует всё-таки сама игра: сверить картинку
source "$(dirname "${BASH_SOURCE[0]}")/env.sh"
export GRADLE_USER_HOME=$engine_native/.cache/gradle
cd "$engine_root/mod" && ./gradlew $([ -n "${ONLINE:-}" ] || echo --offline) --console=plain ${WITH:+"-Pwith=$WITH"} ${PACK:+"-Ppack=$PACK"} ${FLEET:+"-Pfleet=$FLEET"} "$@"

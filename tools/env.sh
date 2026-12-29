# source tools/env.sh — окружение сборки. На C: ничего не пишется: там мало места.
# ENGINE_TARGET=папка — собирать туда: второму рабочему дереву незачем собирать всё заново.
engine_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
mkdir -p "$engine_root"/.cache/{cargo,tmp}
if command -v cygpath > /dev/null; then engine_native=$(cygpath -m "$engine_root"); else engine_native=$engine_root; fi
export CARGO_HOME=$engine_native/.cache/cargo CARGO_TARGET_DIR=${ENGINE_TARGET:-$engine_native/target}
export TEMP=$engine_native/.cache/tmp TMP=$engine_native/.cache/tmp TMPDIR=$engine_native/.cache/tmp

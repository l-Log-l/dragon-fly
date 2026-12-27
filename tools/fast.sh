#!/usr/bin/env bash
# Команда на быстрых ядрах i5-14400F; её дети наследуют выбор: tools/fast.sh КОМАНДА…
powershell.exe -NoProfile -Command "\$p = Get-Process -Id $(cat /proc/$$/winpid); \$p.ProcessorAffinity = 0xFFF; \$p.PriorityClass = 'AboveNormal'" < /dev/null
exec "$@"

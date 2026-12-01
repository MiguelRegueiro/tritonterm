#!/bin/sh

case "$1" in
    kernel)
        # Keep the Android kernel branch and KMI generation when available.
        IFS= read -r release < "${0%/*}/android-kernel" || exit 1
        printf '%s\n' "$release" |
            sed -E 's/^([0-9]+\.[0-9]+\.[0-9]+-android[0-9]+(-[0-9]{1,2})?)(-.*)?$/\1/; t; s/-.*//'
        ;;
    uptime)
        # CLOCK_BOOTTIME avoids the compatibility /proc/uptime in the guest.
        if ! seconds=$(/usr/bin/python3 -IS -c 'import time; print(int(time.clock_gettime(time.CLOCK_BOOTTIME)))' 2>/dev/null); then
            # The APK records the wall-clock boot time for guests without Python.
            read -r boot_time < "${0%/*}/boot-epoch" || exit 1
            now=$(date +%s) || exit 1
            seconds=$((now - boot_time))
        fi
        [ "$seconds" -ge 0 ] || exit 1
        days=$((seconds / 86400))
        hours=$((seconds / 3600 % 24))
        minutes=$((seconds / 60 % 60))
        if [ "$days" -gt 0 ]; then
            printf '%dd %dh %dm\n' "$days" "$hours" "$minutes"
        elif [ "$hours" -gt 0 ]; then
            printf '%dh %dm\n' "$hours" "$minutes"
        elif [ "$seconds" -ge 60 ]; then
            printf '%dm\n' "$minutes"
        else
            printf '%ds\n' "$seconds"
        fi
        ;;
    storage)
        export LC_ALL=C
        df -B1 --output=used,size -- "$HOME" |
            awk 'NR == 2 && $2 > 0 {
                percent = $1 * 100 / $2
                if (ENVIRON["NO_COLOR"] == "" && ENVIRON["TERM"] != "dumb") {
                    # Match the built-in RAM module thresholds and percentage colors.
                    color = percent <= 50 ? 92 : percent <= 80 ? 93 : 91
                    start = sprintf("\033[%dm", color)
                    reset = "\033[39m"
                }
                printf "%.2f GiB / %.2f GiB (%s%.0f%%%s)\n", $1 / 1073741824, $2 / 1073741824, start, percent, reset
            }'
        ;;
    *) exit 1 ;;
esac

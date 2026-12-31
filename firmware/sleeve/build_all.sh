#!/bin/sh
# Builds the firmware of both stages and writes one file per stage to out/, to flash at address 0x0.
# Needs ESP-IDF in this terminal, see firmware/README.md. GitHub runs this for every change of the firmware.
set -eu
cd "$(dirname "$0")"
mkdir -p out

idf.py -B build -DSDKCONFIG=build/sdkconfig build
idf.py -B build -DSDKCONFIG=build/sdkconfig merge-bin -o "$PWD/out/buzzer-sleeve-stage1.bin"

idf.py -B build2 -DSDKCONFIG=build2/sdkconfig -DSDKCONFIG_DEFAULTS="sdkconfig.defaults;sdkconfig.stage2" build
idf.py -B build2 -DSDKCONFIG=build2/sdkconfig -DSDKCONFIG_DEFAULTS="sdkconfig.defaults;sdkconfig.stage2" merge-bin \
    -o "$PWD/out/buzzer-sleeve-stage2.bin"

ls -l out

SUMMARY = "EdgeNetSwitch embedded Linux networking daemon"
DESCRIPTION = "A deterministic C++20 network switching and telemetry platform"
HOMEPAGE = "https://github.com/togunchan/EdgeNetSwitch"

LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://LICENSE;md5=58a8cd0f51446e01a2205b5b877c8baf"

inherit cmake

EXTRA_OECMAKE = " \
    -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_TESTING=OFF \
    -DEDGENETSWITCH_ENABLE_SANITIZERS=OFF \
"

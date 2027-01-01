SUMMARY = "EdgeNetSwitch embedded Linux networking daemon"
DESCRIPTION = "A deterministic C++20 network switching and telemetry platform"
HOMEPAGE = "https://github.com/togunchan/EdgeNetSwitch"

LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://LICENSE;md5=58a8cd0f51446e01a2205b5b877c8baf"

SRC_URI += "file://edgenetswitch.service"

inherit cmake systemd

EXTRA_OECMAKE = " \
    -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_TESTING=OFF \
    -DEDGENETSWITCH_ENABLE_SANITIZERS=OFF \
"

do_install:append() {
    install -d ${D}${sysconfdir}/edgenetswitch
    install -m 0644 ${S}/config/edgenetswitch.json \
        ${D}${sysconfdir}/edgenetswitch/edgenetswitch.json

    install -d ${D}${localstatedir}/lib/edgenetswitch
    ln -s ${sysconfdir}/edgenetswitch \
        ${D}${localstatedir}/lib/edgenetswitch/config

    install -d ${D}${systemd_system_unitdir}
    install -m 0644 ${UNPACKDIR}/edgenetswitch.service \
        ${D}${systemd_system_unitdir}/edgenetswitch.service
}

FILES:${PN} += "${localstatedir}/lib/edgenetswitch"

CONFFILES:${PN} += "${sysconfdir}/edgenetswitch/edgenetswitch.json"

SYSTEMD_SERVICE:${PN} = "edgenetswitch.service"
SYSTEMD_AUTO_ENABLE:${PN} = "enable"

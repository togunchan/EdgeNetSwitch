SUMMARY = "EdgeNetSwitch Yocto learning application"
DESCRIPTION = "Minimal C++ application for validating the Yocto build pipeline"

LICENSE = "CLOSED"

SRC_URI = "file://hello.cpp"

S = "${UNPACKDIR}"

do_compile() {
    ${CXX} ${CXXFLAGS} ${LDFLAGS} hello.cpp -o edgenet-hello
}

do_install() {
    install -d ${D}${bindir}
    install -m 0755 edgenet-hello ${D}${bindir}/edgenet-hello
}
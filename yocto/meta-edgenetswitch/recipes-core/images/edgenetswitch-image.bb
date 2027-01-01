require recipes-core/images/core-image-minimal.bb

SUMMARY = "EdgeNetSwitch Embedded Linux Image"
DESCRIPTION = "Minimal ARM64 Linux image for EdgeNetSwitch"

IMAGE_INSTALL:append = " edgenetswitch iproute2"

IMAGE_FEATURES:append:qemuarm64 = " empty-root-password serial-autologin-root"

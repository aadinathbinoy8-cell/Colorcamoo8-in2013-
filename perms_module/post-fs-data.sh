#!/system/bin/sh
# Runs before the camera HAL starts: whitelist Color Cam for aux lenses
PKG=com.nova.colorcam
setp() { if command -v resetprop >/dev/null 2>&1; then resetprop "$1" "$2"; else setprop "$1" "$2"; fi; }
setp vendor.camera.aux.packagelist "$PKG"
setp persist.vendor.camera.privapp.list "$PKG"

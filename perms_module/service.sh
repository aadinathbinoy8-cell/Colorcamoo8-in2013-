#!/system/bin/sh
PKG=com.nova.colorcam
setp() { if command -v resetprop >/dev/null 2>&1; then resetprop "$1" "$2"; else setprop "$1" "$2"; fi; }
until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done
sleep 5

# Re-assert lens whitelist if post-fs-data failed to stick, then restart camera server
if [ "$(getprop vendor.camera.aux.packagelist)" != "$PKG" ]; then
  setp vendor.camera.aux.packagelist "$PKG"
  setp persist.vendor.camera.privapp.list "$PKG"
  killall cameraserver 2>/dev/null
  pkill -f camera.provider 2>/dev/null
  sleep 3
fi

pm list packages | grep -q "package:$PKG" || exit 0
for p in CAMERA RECORD_AUDIO ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do
  pm grant $PKG android.permission.$p 2>/dev/null
done
cmd appops set $PKG CAMERA allow 2>/dev/null
cmd appops set $PKG RECORD_AUDIO allow 2>/dev/null
cmd deviceidle whitelist +$PKG 2>/dev/null

SKIPUNZIP=0

ui_print "*********************************************"
ui_print " BT HeadUnit Magisk Module v1.1.0"
ui_print " A2DP Sink + AVRCP CT + HFP HF + Audio Route"
ui_print "*********************************************"

if [ "$BOOTMODE" != "true" ]; then
  ui_print "! Warning: installing outside Magisk app"
fi

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/post-fs-data.sh" 0 0 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/set-codec.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755
set_perm "$MODPATH/hfp/prepare-hfp.sh" 0 0 0755

if [ -f "$MODPATH/system/product/overlay/BtHeadunitOverlay/BtHeadunitOverlay.apk" ]; then
  set_perm "$MODPATH/system/product/overlay/BtHeadunitOverlay/BtHeadunitOverlay.apk" 0 0 0644
fi
if [ -f "$MODPATH/system/product/overlay/BtSystemUiOverlay/BtSystemUiOverlay.apk" ]; then
  set_perm "$MODPATH/system/product/overlay/BtSystemUiOverlay/BtSystemUiOverlay.apk" 0 0 0644
fi

ui_print "- /vendor partition is NEVER modified in place."
ui_print "- Reboot to activate Head Unit Bluetooth profiles."

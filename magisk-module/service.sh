#!/system/bin/sh
MODDIR=${0%/*}
LOG=/data/local/tmp/bt_headunit.log
OVERLAY_STATE=/data/local/tmp/bt_headunit_overlay.state
OVERLAY_PKG=com.btbridge.bluetooth.overlay
SYSUI_OVERLAY_PKG=com.btbridge.systemui.overlay

log_msg() {
    echo "[service $(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo boot)] $*" >> "$LOG" 2>/dev/null || true
    log -t bt-headunit "$*" 2>/dev/null || true
}

# Wait for full boot before invoking cmd overlay.
i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 120 ]; do
    sleep 1
    i=$((i + 1))
done

log_msg "Boot completed (waited ${i}s). Verifying Bluetooth Head Unit state..."

# Enable dynamic RRO setting bool/a2dp_sink_automatically_request_audio_focus=true.
if cmd overlay list com.android.bluetooth 2>/dev/null | grep -q "$OVERLAY_PKG"; then
    if cmd overlay enable --user 0 "$OVERLAY_PKG" >>"$LOG" 2>&1; then
        printf 'enabled\n' > "$OVERLAY_STATE"
        log_msg "Enabled RRO overlay $OVERLAY_PKG"
    else
        printf 'enable-failed\n' > "$OVERLAY_STATE"
        log_msg "Failed to enable RRO overlay $OVERLAY_PKG"
    fi
else
    printf 'not-registered\n' > "$OVERLAY_STATE"
    log_msg "RRO overlay $OVERLAY_PKG not registered in OverlayManager"
fi
chmod 0644 "$OVERLAY_STATE" 2>/dev/null || true

# Enable dynamic RRO hiding nMirrorOS CarNavigationRestoreHandle0 (0dp x 0dp).
if cmd overlay list com.android.systemui 2>/dev/null | grep -q "$SYSUI_OVERLAY_PKG"; then
    if cmd overlay enable --user 0 "$SYSUI_OVERLAY_PKG" >>"$LOG" 2>&1; then
        log_msg "Enabled RRO overlay $SYSUI_OVERLAY_PKG"
    else
        log_msg "Failed to enable RRO overlay $SYSUI_OVERLAY_PKG"
    fi
else
    log_msg "RRO overlay $SYSUI_OVERLAY_PKG not registered in OverlayManager"
fi

# Ensure persistent AAC/SBC codec mode + 500ms A2DP Sink buffer patch is mounted after boot.
if ! grep -q " /apex/com.android.bt/lib64/libbluetooth_jni.so " /proc/mounts 2>/dev/null; then
    log_msg "Applying saved codec mode + 500ms buffer patch at boot..."
    /system/bin/sh "$MODDIR/set-codec.sh" apply restart >>"$LOG" 2>&1 || true
fi

# Audit effective properties (if persist.sys.nmirror.pair_companion=true, ROM init overrides HFP HF).
for p in \
    bluetooth.profile.a2dp.sink.enabled \
    bluetooth.profile.avrcp.controller.enabled \
    bluetooth.profile.hfp.hf.enabled \
    bluetooth.profile.pbap.client.enabled \
    bluetooth.profile.map.client.enabled \
    bluetooth.profile.a2dp.source.enabled \
    bluetooth.profile.avrcp.target.enabled \
    bluetooth.profile.hfp.ag.enabled \
    bluetooth.device.class_of_device \
    persist.sys.nmirror.pair_companion \
    persist.sys.nmirror.hfp_audio; do
    log_msg "prop $p=$(getprop "$p")"
done

exit 0

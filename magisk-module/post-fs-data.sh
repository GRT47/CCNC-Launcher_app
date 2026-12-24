#!/system/bin/sh
MODDIR=${0%/*}
LOG=/data/local/tmp/bt_headunit.log
HFP_STATE_FILE=/data/local/tmp/bt_headunit_hfp.state
TMP_STAGE=/mnt/bt_headunit_hfp

log_msg() {
    echo "[post-fs-data $(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo boot)] $*" >> "$LOG" 2>/dev/null || true
    log -t bt-headunit "$*" 2>/dev/null || true
}

set_state() {
    printf '%s\n' "$1" > "$HFP_STATE_FILE" 2>/dev/null || true
    chmod 0644 "$HFP_STATE_FILE" 2>/dev/null || true
    log_msg "hfp_state=$1"
}

: > "$LOG" 2>/dev/null || true
chmod 0644 "$LOG" 2>/dev/null || true
log_msg "Starting BT HeadUnit post-fs-data setup (MODDIR=$MODDIR)"

# Enforce Head Unit Bluetooth profile props early via resetprop when available.
if command -v resetprop >/dev/null 2>&1; then
    resetprop -n bluetooth.profile.a2dp.sink.enabled true
    resetprop -n bluetooth.profile.avrcp.controller.enabled true
    resetprop -n bluetooth.profile.hfp.hf.enabled true
    resetprop -n bluetooth.profile.pbap.client.enabled true
    resetprop -n bluetooth.profile.map.client.enabled true
    resetprop -n bluetooth.profile.a2dp.source.enabled false
    resetprop -n bluetooth.profile.avrcp.target.enabled false
    resetprop -n bluetooth.profile.hfp.ag.enabled false
    resetprop -n bluetooth.device.class_of_device 36,4,8
    log_msg "Applied resetprop overrides for BT HeadUnit roles and CoD=36,4,8"
else
    log_msg "resetprop not found; relying on system.prop"
fi

# Skip vendor HFP bind-mount if nMirror ROM HFP patch is enabled (avoid double mount).
if [ "$(getprop persist.sys.nmirror.hfp_audio)" = "true" ]; then
    set_state "skipped-nmirror-active"
    log_msg "persist.sys.nmirror.hfp_audio=true; leaving HFP vendor route to ROM"
    exit 0
fi

# Guard: only apply legacy Qualcomm speaker/mic HFP route on supported Samsung vendor layouts.
vendor_id="$(getprop ro.product.vendor.manufacturer) $(getprop ro.vendor.product.manufacturer) $(getprop ro.vendor.build.fingerprint)"
case "$vendor_id" in
    *[Ss]amsung*) ;;
    *)
        set_state "skipped-unsupported-vendor"
        log_msg "Non-Samsung vendor detected; skipping SM-G986N HFP SCO route"
        exit 0
        ;;
esac

if [ -s /vendor/lib/libhfp_pal.so ] || [ -s /vendor/lib64/libhfp_pal.so ]; then
    set_state "skipped-pal-layout"
    log_msg "Qualcomm PAL layout detected; skipping legacy libhfp.so route"
    exit 0
fi

for req in /vendor/etc/mixer_paths.xml /vendor/etc/audio_platform_info_intcodec.xml /vendor/lib/libhfp.so; do
    if [ ! -s "$req" ]; then
        set_state "skipped-missing-files"
        log_msg "Missing required vendor file: $req"
        exit 0
    fi
done

case "$(getprop init.svc.vendor.audio-hal)" in
    running|restarting)
        set_state "skipped-audio-hal-running"
        log_msg "vendor.audio-hal already running; skipping HFP bind-mount"
        exit 0
        ;;
esac

# Pick a writable staging tmpfs (never write to /vendor).
mkdir -p "$TMP_STAGE" 2>/dev/null || true
if ! mount -t tmpfs -o mode=0755,size=4M tmpfs "$TMP_STAGE" 2>>"$LOG"; then
    TMP_STAGE="$MODDIR/hfp_stage"
    rm -rf "$TMP_STAGE"
    mkdir -p "$TMP_STAGE" || {
        set_state "failed-stage-mkdir"
        exit 0
    }
fi

MOUNTED=""
COMMITTED=false

cleanup() {
    if [ "$COMMITTED" = "false" ]; then
        for target in $MOUNTED; do
            umount -l "$target" 2>>"$LOG" || true
        done
        if [ "$TMP_STAGE" = "/mnt/bt_headunit_hfp" ]; then
            umount -l "$TMP_STAGE" 2>>"$LOG" || true
            rmdir "$TMP_STAGE" 2>/dev/null || true
        else
            rm -rf "$TMP_STAGE" 2>/dev/null || true
        fi
    fi
}
trap cleanup 0

if ! /system/bin/sh "$MODDIR/hfp/prepare-hfp.sh" /vendor "$TMP_STAGE" "$MODDIR/hfp/hfp-paths.xml" >>"$LOG" 2>&1; then
    set_state "failed-prepare"
    log_msg "prepare-hfp.sh failed; vendor untouched"
    exit 0
fi

chown 0:0 "$TMP_STAGE"/* || { set_state "failed-chown"; exit 0; }
chmod 0644 "$TMP_STAGE"/* || { set_state "failed-chmod"; exit 0; }
chcon u:object_r:vendor_configs_file:s0 "$TMP_STAGE/mixer_paths.xml" "$TMP_STAGE/audio_platform_info_intcodec.xml" || {
    set_state "failed-chcon-xml"
    exit 0
}
chcon u:object_r:vendor_file:s0 "$TMP_STAGE/libhfp.so" || {
    set_state "failed-chcon-lib"
    exit 0
}

for rel in etc/mixer_paths.xml etc/audio_platform_info_intcodec.xml lib/libhfp.so; do
    src="$TMP_STAGE/${rel##*/}"
    dst="/vendor/$rel"
    if ! mount -o bind "$src" "$dst" >>"$LOG" 2>&1; then
        set_state "failed-mount-${rel##*/}"
        log_msg "Bind-mount failed for $dst"
        exit 0
    fi
    MOUNTED="$dst $MOUNTED"
done

COMMITTED=true
trap - 0
set_state "applied"
log_msg "Applied SM-G986N HFP SCO vendor bind-mounts successfully (RX=41 TX=31 ASM=34 mic_gain=105)"

# Apply saved AAC/SBC codec mode + 500ms A2DP Sink buffer patch before Bluetooth starts if APEX is ready.
if [ -s /apex/com.android.bt/lib64/libbluetooth_jni.so ]; then
    /system/bin/sh "$MODDIR/set-codec.sh" apply norestart >>"$LOG" 2>&1 || log_msg "Deferred codec/buf500 apply to service.sh"
fi
exit 0

#!/system/bin/sh
# Switch A2DP Sink codec mode between "aac" (original) and "sbc" (low-latency),
# and apply the verified 500ms (22,050 frame @ 44.1kHz) AAudio buffer expansion patch
# to BtifAvrcpAudioTrackCreate / BtifAvrcpAudioErrorHandle in BOTH modes.
#
# Never modifies /apex in place: uses a verified tmpfs copy bind-mounted into both
# the global mount namespace (for boot inheritance) and zygote64's mount namespace
# (so live switching takes effect immediately without rebooting).
# Usage: set-codec.sh [aac|sbc|apply] [norestart]
set -eu

MODE_FILE=/data/local/tmp/bt_headunit_codec.mode
LOG=/data/local/tmp/bt_headunit.log
TARGET=/apex/com.android.bt/lib64/libbluetooth_jni.so
STAGE=/mnt/bt_headunit_codec
PATCHED_AAC="$STAGE/libbluetooth_jni_aac_buf500.so"
PATCHED_SBC="$STAGE/libbluetooth_jni_sbc_buf500.so"

# Verified offsets & bytes for SM-G986N Android 16 (BP4A.251205.006)
# 1) A2DP_InitCodecConfigAacSink (SBC mode only)
AAC_OFFSET=7588752
AAC_ORIG_HEX="a0 00 00 b4 a8 cc ff f0"
AAC_PATCH_HEX="e0 03 1f 2a c0 03 5f d6"

# 2) A2DP Sink AAudio 500ms (22,050 frame) buffer trampoline in LOAD 2 slack (0xcbf940..0xcbfac3)
LOAD2_OFF=208          # 0xd0 (p_filesz & p_memsz of LOAD 2, vaddr=0x2d8000)
LOAD2_ORIG_HEX="30 79 9e 00 00 00 00 00 30 79 9e 00 00 00 00 00"
LOAD2_NEW_HEX="30 7b 9e 00 00 00 00 00 30 7b 9e 00 00 00 00 00"
CAVE_OFF=13367616      # 0xcbf940 (387 bytes, inside 1744-byte zero slack 0xcbf930..0xcc0000)
SITE1_OFF=6683516      # 0x65fb7c (BtifAvrcpAudioTrackCreate -> setPerformanceMode)
SITE1_ORIG_HEX="a1 7a 19 94"
SITE2_OFF=6686312      # 0x660668 (BtifAvrcpAudioErrorHandle -> setPerformanceMode)
SITE2_ORIG_HEX="e6 77 19 94"
SITE3_OFF=6683640      # 0x65fbf8 (BtifAvrcpAudioTrackCreate -> getBufferSizeInFrames)
SITE3_ORIG_HEX="92 7a 19 94"
SITE4_OFF=6686504      # 0x660728 (BtifAvrcpAudioErrorHandle -> requestStart)
SITE4_ORIG_HEX="ca 77 19 94"
BUF500_SIG_HEX="fd 7b be a9 f3 53 01 a9"

log_msg() {
    echo "[set-codec $(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo boot)] $*" >> "$LOG" 2>/dev/null || true
    log -t bt-headunit "$*" 2>/dev/null || true
}

ACTION="${1:-apply}"
RESTART="${2:-restart}"

if [ "$ACTION" = "apply" ]; then
    if [ -f "$MODE_FILE" ]; then
        MODE="$(head -n 1 "$MODE_FILE" 2>/dev/null | tr -d '[:space:]')"
    else
        MODE="aac"
    fi
else
    MODE="$ACTION"
fi

case "$MODE" in
    aac|sbc) ;;
    *)
        echo "Invalid codec mode: $MODE (expected aac or sbc)" >&2
        exit 1
        ;;
esac

if [ "$ACTION" != "apply" ]; then
    printf '%s\n' "$MODE" > "$MODE_FILE"
    chmod 0644 "$MODE_FILE"
fi

if [ ! -s "$TARGET" ]; then
    log_msg "Target library not ready yet: $TARGET"
    exit 1
fi

is_mounted_here() {
    grep -q " $TARGET " /proc/mounts 2>/dev/null
}

is_mounted_in_zygote() {
    zpid="$(pidof zygote64 2>/dev/null | awk '{print $1}' || true)"
    [ -n "$zpid" ] && [ -x /system/bin/nsenter ] || return 1
    nsenter -t "$zpid" -m -- grep -q " $TARGET " /proc/mounts 2>/dev/null
}

unmount_here() {
    while is_mounted_here; do
        umount -l "$TARGET" 2>>"$LOG" || break
    done
}

unmount_in_zygote() {
    zpid="$(pidof zygote64 2>/dev/null | awk '{print $1}' || true)"
    [ -n "$zpid" ] && [ -x /system/bin/nsenter ] || return 0
    while nsenter -t "$zpid" -m -- grep -q " $TARGET " /proc/mounts 2>/dev/null; do
        nsenter -t "$zpid" -m -- umount -l "$TARGET" 2>>"$LOG" || break
    done
}

read_hex() {
    dd if="$1" bs=1 skip="$2" count="$3" 2>/dev/null | od -An -tx1 | tr -s ' ' | sed 's/^ //;s/ $//'
}

write_buf500_trampoline() {
    out_file="$1"
    printf '%b' \
        '\375\173\276\251\363\123\001\251\375\003\000\221\363\003\000\252\141\001\200\122\053\373\377\227\340\003\037\252\241\010\000\020' \
        '\020\373\377\227\000\001\000\265\300\007\000\020\101\000\200\122\134\376\377\227\000\001\000\264\301\007\000\020\011\373\377\227' \
        '\240\000\000\264\364\003\000\252\340\003\023\252\101\304\212\122\200\002\077\326\363\123\101\251\375\173\302\250\300\003\137\326' \
        '\375\173\276\251\363\123\001\251\375\003\000\221\363\003\000\252\340\003\037\252\141\007\000\020\372\372\377\227\000\001\000\265' \
        '\000\005\000\020\101\000\200\122\106\376\377\227\000\001\000\264\201\006\000\020\363\372\377\227\240\000\000\264\364\003\000\252' \
        '\340\003\023\252\101\304\212\122\200\002\077\326\340\003\023\252\024\373\377\227\363\123\101\251\375\173\302\250\300\003\137\326' \
        '\375\173\276\251\363\123\001\251\375\003\000\221\363\003\000\252\340\003\037\252\141\004\000\020\342\372\377\227\000\001\000\265' \
        '\000\002\000\020\101\000\200\122\056\376\377\227\000\001\000\264\201\003\000\020\333\372\377\227\240\000\000\264\364\003\000\252' \
        '\340\003\023\252\101\304\212\122\200\002\077\326\340\003\023\252\000\373\377\227\363\123\101\251\375\173\302\250\300\003\137\326' \
        '\154\151\142\141\141\165\144\151\157\056\163\157\000\000\000\000' \
        '\101\101\165\144\151\157\123\164\162\145\141\155\102\165\151\154\144\145\162\137\163\145\164\102\165\146\146\145\162\103\141\160\141\143\151\164\171\111\156\106\162\141\155\145\163\000\000\000' \
        '\101\101\165\144\151\157\123\164\162\145\141\155\137\163\145\164\102\165\146\146\145\162\123\151\172\145\111\156\106\162\141\155\145\163\000' \
        | dd of="$out_file" bs=1 seek="$CAVE_OFF" count=387 conv=notrunc 2>/dev/null
}

apply_buf500_patch() {
    f="$1"
    if [ "$(read_hex "$f" "$LOAD2_OFF" 16)" != "$LOAD2_ORIG_HEX" ]; then
        log_msg "buf500 skipped: LOAD2 phdr mismatch"
        return 1
    fi
    if [ "$(read_hex "$f" "$SITE1_OFF" 4)" != "$SITE1_ORIG_HEX" ] \
        || [ "$(read_hex "$f" "$SITE2_OFF" 4)" != "$SITE2_ORIG_HEX" ] \
        || [ "$(read_hex "$f" "$SITE3_OFF" 4)" != "$SITE3_ORIG_HEX" ] \
        || [ "$(read_hex "$f" "$SITE4_OFF" 4)" != "$SITE4_ORIG_HEX" ]; then
        log_msg "buf500 skipped: call site signature mismatch"
        return 1
    fi
    nonzero="$(dd if="$f" bs=1 skip="$CAVE_OFF" count=387 2>/dev/null | od -An -v -tx1 | tr -d ' \n' | tr -d '0')"
    if [ -n "$nonzero" ]; then
        log_msg "buf500 skipped: cave region not zero"
        return 1
    fi

    # 1) Extend LOAD 2 p_filesz & p_memsz by 0x200 (0x9e7930 -> 0x9e7b30)
    printf '\060\173\236\000\000\000\000\000\060\173\236\000\000\000\000\000' \
        | dd of="$f" bs=1 seek="$LOAD2_OFF" count=16 conv=notrunc 2>/dev/null
    # 2) Write 387-byte ARM64 trampoline at 0xcbf940
    write_buf500_trampoline "$f"
    # 3) Redirect the 4 AAudio call sites
    printf '\161\177\031\224' | dd of="$f" bs=1 seek="$SITE1_OFF" count=4 conv=notrunc 2>/dev/null
    printf '\266\174\031\224' | dd of="$f" bs=1 seek="$SITE2_OFF" count=4 conv=notrunc 2>/dev/null
    printf '\152\177\031\224' | dd of="$f" bs=1 seek="$SITE3_OFF" count=4 conv=notrunc 2>/dev/null
    printf '\266\174\031\224' | dd of="$f" bs=1 seek="$SITE4_OFF" count=4 conv=notrunc 2>/dev/null

    if [ "$(read_hex "$f" "$LOAD2_OFF" 16)" != "$LOAD2_NEW_HEX" ] \
        || [ "$(read_hex "$f" "$CAVE_OFF" 8)" != "$BUF500_SIG_HEX" ]; then
        log_msg "buf500 patch verification failed"
        return 1
    fi
    return 0
}

ensure_stage() {
    mkdir -p "$STAGE" 2>/dev/null || true
    if grep -q " $STAGE " /proc/mounts 2>/dev/null; then
        mount -o remount,size=48M "$STAGE" 2>/dev/null || true
    else
        mount -t tmpfs -o mode=0755,size=48M tmpfs "$STAGE" >>"$LOG" 2>&1 || {
            log_msg "Failed to mount tmpfs at $STAGE"
            exit 1
        }
    fi
}

if [ "$MODE" = "sbc" ]; then
    PATCHED="$PATCHED_SBC"
else
    PATCHED="$PATCHED_AAC"
fi

# Stop BT before swapping tmpfs files so unlinked old .so pages release immediately.
if [ "$RESTART" != "norestart" ]; then
    log_msg "Stopping Bluetooth to apply $MODE + 500ms buffer patch..."
    svc bluetooth disable >>"$LOG" 2>&1 || true
    sleep 2
    bt_pid="$(pidof com.android.bluetooth 2>/dev/null || true)"
    if [ -n "$bt_pid" ]; then
        kill -9 "$bt_pid" 2>/dev/null || true
        sleep 1
    fi
fi

ensure_stage

# Reuse existing verified file only if both buf500 and codec signatures already match.
need_build=true
if [ -s "$PATCHED" ]; then
    if [ "$(read_hex "$PATCHED" "$CAVE_OFF" 8)" = "$BUF500_SIG_HEX" ]; then
        if [ "$MODE" = "aac" ] && [ "$(read_hex "$PATCHED" "$AAC_OFFSET" 8)" = "$AAC_ORIG_HEX" ]; then
            need_build=false
        elif [ "$MODE" = "sbc" ] && [ "$(read_hex "$PATCHED" "$AAC_OFFSET" 8)" = "$AAC_PATCH_HEX" ]; then
            need_build=false
        fi
    fi
fi

if [ "$need_build" = true ]; then
    unmount_in_zygote
    unmount_here
    rm -f "$STAGE"/*.so 2>/dev/null || true

    orig_size="$(wc -c < "$TARGET")"
    cp "$TARGET" "$PATCHED" || { log_msg "cp failed"; exit 1; }

    buf_ok=false
    if apply_buf500_patch "$PATCHED"; then
        buf_ok=true
        log_msg "Applied 500ms A2DP Sink AAudio buffer patch (22,050 frames)"
    fi

    if [ "$MODE" = "sbc" ]; then
        if [ "$(read_hex "$PATCHED" "$AAC_OFFSET" 8)" != "$AAC_ORIG_HEX" ]; then
            rm -f "$PATCHED"
            log_msg "Unexpected bytes at AAC offset $AAC_OFFSET; refusing to patch"
            echo "Signature mismatch in libbluetooth_jni.so; safe abort." >&2
            exit 2
        fi
        printf '\340\003\037\052\300\003\137\326' | dd of="$PATCHED" bs=1 seek="$AAC_OFFSET" count=8 conv=notrunc 2>/dev/null
        if [ "$(read_hex "$PATCHED" "$AAC_OFFSET" 8)" != "$AAC_PATCH_HEX" ]; then
            rm -f "$PATCHED"
            log_msg "SBC patch verification failed"
            exit 1
        fi
        log_msg "Applied SBC mode patch (AAC Sink SEP disabled)"
    fi

    if [ "$MODE" = "aac" ] && [ "$buf_ok" = false ]; then
        rm -f "$PATCHED"
        log_msg "AAC mode running unpatched (buf500 signature mismatch)"
        [ "$RESTART" != "norestart" ] && svc bluetooth enable >>"$LOG" 2>&1 || true
        echo "OK:$MODE"
        exit 0
    fi

    if [ "$(wc -c < "$PATCHED")" != "$orig_size" ]; then
        rm -f "$PATCHED"
        log_msg "Patched library size mismatch"
        exit 1
    fi
    chown 0:0 "$PATCHED"
    chmod 0644 "$PATCHED"
    chcon u:object_r:system_lib_file:s0 "$PATCHED" || {
        rm -f "$PATCHED"
        log_msg "chcon failed"
        exit 1
    }
fi

unmount_in_zygote
unmount_here
mount -o bind "$PATCHED" "$TARGET" >>"$LOG" 2>&1 || {
    log_msg "Global bind-mount failed for $TARGET"
    exit 1
}

zpid="$(pidof zygote64 2>/dev/null | awk '{print $1}' || true)"
if [ -n "$zpid" ] && [ -x /system/bin/nsenter ]; then
    nsenter -t "$zpid" -m -- mount -o bind "$PATCHED" "$TARGET" >>"$LOG" 2>&1 || {
        log_msg "zygote64 bind-mount failed for $TARGET"
        exit 1
    }
fi

log_msg "Mounted mode=$MODE + 500ms buffer ($PATCHED)"

if [ "$RESTART" != "norestart" ]; then
    log_msg "Starting Bluetooth with patched libbluetooth_jni.so..."
    svc bluetooth enable >>"$LOG" 2>&1 || true
fi

echo "OK:$MODE"
exit 0

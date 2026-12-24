#!/system/bin/sh
# Safely prepare patched copies of Qualcomm legacy HFP files off /vendor.
# Usage: sh prepare-hfp.sh VENDOR_DIR EMPTY_OUTPUT_DIR HFP_PATHS_XML
set -eu
[ "$#" -eq 3 ] || { echo "Usage: $0 VENDOR_DIR OUTPUT_DIR HFP_PATHS_XML" >&2; exit 1; }

vendor_dir=$1
output_dir=$2
paths_file=$3
mixer="$vendor_dir/etc/mixer_paths.xml"
platform="$vendor_dir/etc/audio_platform_info_intcodec.xml"
library="$vendor_dir/lib/libhfp.so"

fail() {
    echo "prepare-hfp failed: $*" >&2
    exit 1
}

for f in "$mixer" "$platform" "$library" "$paths_file"; do
    [ -s "$f" ] || fail "missing or empty file: $f"
done
[ -d "$output_dir" ] || fail "output directory missing: $output_dir"

for name in mixer_paths.xml audio_platform_info_intcodec.xml libhfp.so; do
    if [ -e "$output_dir/$name" ] || [ -L "$output_dir/$name" ]; then
        fail "output already exists: $name"
    fi
done

[ "$(grep -Ec '^[[:space:]]*</mixer>[[:space:]]*$' "$mixer")" = 1 ] || fail "mixer closing tag missing or ambiguous"
grep -Eq '^[[:space:]]*<path[[:space:]]+name="call-dual-speaker-mic"[[:space:]]*>' "$mixer" || fail "call-dual-speaker-mic subpath missing"

for section in pcm_ids config_params; do
    [ "$(grep -Ec "^[[:space:]]*</$section>[[:space:]]*$" "$platform")" = 1 ] || fail "platform section missing or ambiguous: $section"
done

if grep -E 'name="USECASE_AUDIO_HFP_SCO(_WB)?"|key="hfp_pcm_dev_id"' "$platform" | \
    grep -Evq '^[[:space:]]*<(usecase|param)[[:space:]][^>]*\/>[[:space:]]*$'; then
    fail "unsupported multiline platform HFP entry"
fi

# Rebuild mixer_paths.xml with SM-G986N HFP paths appended before </mixer>.
sed -E '/^[[:space:]]*<path[[:space:]]+name="hfp-sco(-wb)?( speaker| headphones)?"[[:space:]]*>[[:space:]]*$/,/^[[:space:]]*<\/path>[[:space:]]*$/d
/^[[:space:]]*<\/mixer>[[:space:]]*$/,$d' "$mixer" > "$output_dir/mixer_paths.xml"
sed '1d;$d' "$paths_file" >> "$output_dir/mixer_paths.xml"
printf '\n' >> "$output_dir/mixer_paths.xml"
sed -nE '/^[[:space:]]*<\/mixer>[[:space:]]*$/,$p' "$mixer" >> "$output_dir/mixer_paths.xml"

# Replace/add HFP PCM IDs and ASM device id (RX=41, TX=31, ASM=34).
sed -E '/^[[:space:]]*<usecase[[:space:]][^>]*name="USECASE_AUDIO_HFP_SCO(_WB)?"[^>]*\/>[[:space:]]*$/d
/^[[:space:]]*<param[[:space:]][^>]*key="hfp_pcm_dev_id"[^>]*\/>[[:space:]]*$/d
/^[[:space:]]*<\/pcm_ids>[[:space:]]*$/i\
        <usecase name="USECASE_AUDIO_HFP_SCO" type="in" id="31" />\
        <usecase name="USECASE_AUDIO_HFP_SCO" type="out" id="41" />\
        <usecase name="USECASE_AUDIO_HFP_SCO_WB" type="in" id="31" />\
        <usecase name="USECASE_AUDIO_HFP_SCO_WB" type="out" id="41" />
/^[[:space:]]*<\/config_params>[[:space:]]*$/i\
        <param key="hfp_pcm_dev_id" value="34"/>' "$platform" > "$output_dir/audio_platform_info_intcodec.xml"

# Patch libhfp.so RX volume mixer control name in copy only (length preserved).
old_control='Internal HFP RX Volume'
new_control='Playback 34 Volume'
matches=$(LC_ALL=C grep -aobF "$old_control" "$library" || true)
control=$old_control
if [ -z "$matches" ]; then
    control=$new_control
    matches=$(LC_ALL=C grep -aobF "$control" "$library" || true)
fi
[ "$(printf '%s\n' "$matches" | grep -Ec "^[0-9]+:$control$")" = 1 ] || fail "RX volume string missing or ambiguous"
offset=${matches%%:*}
end=$((offset + ${#control}))
terminator=$(dd if="$library" bs=1 skip="$end" count=1 2>/dev/null | od -An -tu1 | tr -d '[:space:]')
[ "$terminator" = 0 ] || fail "RX volume string is not NUL terminated"

cp "$library" "$output_dir/libhfp.so"
if [ "$control" = "$old_control" ]; then
    printf 'Playback 34 Volume\000\000\000\000\000' | \
        dd of="$output_dir/libhfp.so" bs=1 seek="$offset" count=23 conv=notrunc 2>/dev/null
    expected=$(printf 'Playback 34 Volume\000\000\000\000\000' | od -An -tx1)
    actual=$(dd if="$output_dir/libhfp.so" bs=1 skip="$offset" count=23 2>/dev/null | od -An -tx1)
    [ "$actual" = "$expected" ] || fail "RX volume replacement verification failed"
fi

[ "$(wc -c < "$library")" = "$(wc -c < "$output_dir/libhfp.so")" ] || fail "libhfp.so size changed"
echo "prepare-hfp succeeded (control=$control offset=$offset)"

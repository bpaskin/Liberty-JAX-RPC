#!/bin/sh
#
# Install Liberty feature manifests and their OSGi bundles from the ESA archives.
# Run this script from the source checkout or from the extracted distribution.
set -eu

usage() {
    printf 'Usage: %s [--extension-lib PATH]\n' "${0##*/}"
    printf 'Installs all four Liberty features.\n'
    printf 'The default destination is $WLP_USER_DIR/extension/lib or /Applications/IBM/usr/extension/lib.\n'
}

case "$#:${1:-}" in
    0:) extension_lib="${WLP_USER_DIR:-/Applications/IBM/usr}/extension/lib" ;;
    1:-h|1:--help) usage; exit 0 ;;
    2:--extension-lib)
        if [ -z "$2" ]; then
            usage >&2
            exit 2
        fi
        extension_lib="$2"
        ;;
    *) usage >&2; exit 2 ;;
esac

# The extracted distribution has the ESAs next to the script. Maven puts them
# in target/ when the script is run from the source checkout.
script_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
if [ -f "$script_dir/jaxrpc-1.1.esa" ] || [ -f "$script_dir/jaxrpcJakarta-1.1.esa" ]; then
    archives="$script_dir"
else
    archives="$script_dir/../target"
fi
case "$extension_lib" in
    /*) ;;
    *) extension_lib="$PWD/$extension_lib" ;;
esac

staging=$(mktemp -d "${TMPDIR:-/tmp}/liberty-jaxrpc-install.XXXXXX")
pending=
cleanup() {
    if [ -n "$pending" ]; then
        rm -f "$pending"
    fi
    rm -rf "$staging"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
mkdir "$staging/features"

stage_feature() {
    feature_name=$1
    bundle_name=$2
    archive="$archives/$feature_name.esa"
    if [ ! -f "$archive" ]; then
        printf 'Missing %s. Run mvn package or extract the distribution ZIP.\n' "$archive" >&2
        exit 1
    fi

    # Accept only the expected top-level bundle and the standard ESA manifest.
    entries=$(unzip -Z1 "$archive")
    if ! bundle=$(printf '%s\n' "$entries" | awk -v prefix="${bundle_name}_" '
        index($0, prefix) == 1 && substr($0, length(prefix) + 1) ~ /^[0-9][[:alnum:]._+-]*[.]jar$/ {
            entry = $0
            count++
        }
        END { if (count != 1) exit 1; print entry }
    '); then
        printf 'Expected one %s bundle in %s.\n' "$bundle_name" "$archive" >&2
        exit 1
    fi

    manifest="$staging/features/com.ibm.jaxrpc.$feature_name.mf"
    unzip -p "$archive" "$bundle" > "$staging/$bundle"
    unzip -p "$archive" OSGI-INF/SUBSYSTEM.MF > "$manifest"
    if [ ! -s "$staging/$bundle" ] ||
       ! tr -d '\r' < "$manifest" | grep -Fxq "IBM-ShortName: $feature_name"; then
        printf 'Invalid bundle or feature manifest in %s.\n' "$archive" >&2
        exit 1
    fi
}

# Stage all four features before changing the destination.
stage_feature jaxrpc-1.1 com.ibm.jaxrpc
stage_feature jsr109-1.1 com.ibm.jaxrpc.jsr109
stage_feature jaxrpcJakarta-1.1 com.ibm.jaxrpc.jakarta
stage_feature jsr109Jakarta-1.1 com.ibm.jaxrpc.jsr109.jakarta

install_file() {
    source_file=$1
    destination_dir=$2
    destination_file="$destination_dir/${source_file##*/}"
    if [ -d "$destination_file" ]; then
        printf 'Cannot install %s because it is a directory.\n' "$destination_file" >&2
        exit 1
    fi
    if cmp -s "$source_file" "$destination_file"; then
        return
    fi
    # Stage on the destination filesystem so the rename replaces the file atomically.
    pending=$(mktemp "$destination_dir/.jaxrpc-install.XXXXXX")
    cp "$source_file" "$pending"
    chmod 644 "$pending"
    mv -f "$pending" "$destination_file"
    pending=
}

# Copy bundles before publishing the manifests that reference them.
mkdir -p "$extension_lib/features"
for staged_bundle in "$staging"/*.jar; do
    install_file "$staged_bundle" "$extension_lib"
done
for staged_manifest in "$staging"/features/*.mf; do
    install_file "$staged_manifest" "$extension_lib/features"
done

printf 'Installed all four Liberty features in %s\n' "$extension_lib"

#!/bin/sh
set -eu
die() { echo "ryNet: $1" >&2; exit 1; }
[ -r /etc/openwrt_release ] || die "this is not OpenWrt"
. /etc/openwrt_release
case "$DISTRIB_ARCH" in
	aarch64_cortex-a53 | aarch64_cortex-a72 | aarch64_cortex-a76 | aarch64_generic | x86_64) ;;
	*) die "no build for $DISTRIB_ARCH, only for aarch64 and x86_64" ;;
esac
command -v nft >/dev/null || die "OpenWrt 22.03 or newer is needed"
[ "$(df -k /overlay 2>/dev/null | awk 'END {print $4}')" -ge 20000 ] 2>/dev/null || [ "$(df -k / | awk 'END {print $4}')" -ge 20000 ] || die "20 MB of free space is needed"
[ -z "${RYNET_PASSWORD:-}" ] || [ ${#RYNET_PASSWORD} -ge 8 ] || die "the password is shorter than 8 characters"
if command -v apk >/dev/null; then type=apk; else type=ipk; fi
file=/tmp/rynet.$type
trap 'rm -f "$file"' EXIT
echo "ryNet: downloading"
wget -qO "$file" "${RYNET_URL:-https://dl.rynet.app/router/openwrt}/$DISTRIB_ARCH/latest.$type" || die "the download failed"
if [ $type = apk ]; then
	apk update >/dev/null || true
	apk add --allow-untrusted "$file"
else
	opkg update >/dev/null || true
	opkg install "$file"
fi
[ -z "${RYNET_ADDRESS:-}" ] || uci set rynet.main.address="$RYNET_ADDRESS"
[ -z "${RYNET_PASSWORD:-}" ] || uci set rynet.main.password="$RYNET_PASSWORD"
if [ -n "$(uci changes rynet)" ]; then
	uci commit rynet
	service rynet restart
fi
sleep 3
echo "ryNet: ready. Panel: http://$(uci -q get rynet.main.address)"

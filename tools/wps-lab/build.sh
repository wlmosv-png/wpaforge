#!/bin/sh
# 造一个最小 initramfs：Debian 6.12 内核 + mac80211_hwsim（虚拟 802.11 链路）
# + hostapd(WPS AP) + wpa_supplicant(WPS PIN registrar) + wpa_cli
set -e
V="${V:-/workspace/vlab}"
R=$V/root
KVER=6.12.122+deb13-arm64

rm -rf "$R" "$V/initrd.cpio" "$V/initrd.cpio.gz"
for d in bin sbin etc proc sys dev tmp var/run; do mkdir -p "$R/$d"; done
mkdir -p "$R/usr/bin" "$R/usr/sbin" "$R/lib/modules" "$R/usr/lib/aarch64-linux-gnu"

# ---- busybox（静态）
mkdir -p "$V/x/busybox"
dpkg-deb -x "$V"/busybox-static_*.deb "$V/x/busybox"
cp "$V/x/busybox/usr/bin/busybox" "$R/bin/busybox"
chmod 755 "$R/bin/busybox"

# ---- hostapd / wpa_supplicant / wpa_cli
cp /workspace/hd/root/usr/sbin/hostapd "$R/usr/sbin/hostapd"
mkdir -p "$V/x/wpa"
dpkg-deb -x "$V"/wpasupplicant_*.deb "$V/x/wpa"
for b in wpa_supplicant wpa_cli; do
  src=$(find "$V/x/wpa" -name "$b" -type f | head -1)
  cp "$src" "$R/usr/sbin/$b"
done
chmod 755 "$R/usr/sbin/"*

# ---- 依赖库（同一 Debian/arm64，直接 ldd 拷）
for b in "$R/usr/sbin/hostapd" "$R/usr/sbin/wpa_supplicant" "$R/usr/sbin/wpa_cli"; do
  ldd "$b" 2>/dev/null | awk '/=> \//{print $3}'
done | sort -u | while read -r lib; do
  [ -f "$lib" ] && cp -L "$lib" "$R/usr/lib/aarch64-linux-gnu/"
done
# 动态加载器
cp -L /lib/ld-linux-aarch64.so.1 "$R/lib/" 2>/dev/null || true
mkdir -p "$R/lib64"; cp -L /lib/ld-linux-aarch64.so.1 "$R/lib64/ld-linux-aarch64.so.1" 2>/dev/null || true

# ---- 内核模块（只取需要的，xz 解压）
KM=$(find "$V/kern" -path "*$KVER*" -name "*.ko.xz" | head -1)
[ -n "$KM" ] || { echo "no modules found"; exit 1; }
MODBASE=$(dirname "$(dirname "$KM")")
mkdir -p "$R/lib/modules/$KVER"
for name in cfg80211 mac80211 mac80211_hwsim rfkill libarc4; do
  f=$(find "$V/kern" -name "$name.ko.xz" | head -1)
  [ -n "$f" ] || continue
  rel=${f#"$V/kern"}
  dst="$R${rel%.xz}"
  mkdir -p "$(dirname "$dst")"
  xz -dc "$f" > "$dst"
done
echo "modules copied: $(find "$R/lib/modules" -name '*.ko' | wc -l)"

# ---- hostapd 配置：本机当 WPS AP（enrollee），AP PIN = 12345670
cat > "$R/etc/hostapd.conf" <<'EOF'
interface=wlan0
driver=nl80211
ctrl_interface=/var/run/hostapd
ssid=WPAForge-Lab
hw_mode=g
channel=6
country_code=CN
wps_state=2
ap_setup_locked=0
wps_independent=1
ap_pin=12345670
config_methods=label keypad
device_type=6-0050F204-1
os_version=01020300
wpa=2
wpa_passphrase=labtest12345
wpa_key_mgmt=WPA-PSK
rsn_pairwise=CCMP
EOF

# ---- wpa_supplicant 配置：作为 registrar 攻击上面的 AP
cat > "$R/etc/wpa_supplicant.conf" <<'EOF'
ctrl_interface=/var/run/wpa_supplicant
update_config=1
EOF

# ---- init
cat > "$R/init" <<'EOF'
#!/bin/busybox sh
/bin/busybox --install -s
mount -t proc proc /proc
mount -t sysfs sys /sys
mount -t devtmpfs dev /dev 2>/dev/null
mkdir -p /var/run /dev/shm

echo "=== insmod ==="
depmod -a 6.12.122+deb13-arm64 2>&1 | head -3
modprobe mac80211_hwsim radios=2 2>&1 | head -5
sleep 3
ip link set wlan0 up 2>/dev/null
ip link set wlan1 up 2>/dev/null
echo "--- phy ---"; iw dev 2>/dev/null | head -12

echo "=== 启动 WPS AP (hostapd) ==="
hostapd -B -f /tmp/hostapd.log /etc/hostapd.conf 2>&1 | head -5
sleep 4

echo "=== 启动 registrar (wpa_supplicant) ==="
wpa_supplicant -B -Dnl80211 -i wlan1 -c /etc/wpa_supplicant.conf -f /tmp/wpa.log -dd 2>&1 | head -5
sleep 3
wpa_cli -i wlan1 scan >/dev/null 2>&1
sleep 6
echo "--- scan_results ---"
wpa_cli -i wlan1 scan_results 2>&1 | head -10
BSSID=$(wpa_cli -i wlan1 scan_results 2>/dev/null | awk '/WPAForge-Lab/{print $1; exit}')
echo "=== 目标 BSSID: $BSSID ==="
[ -z "$BSSID" ] && { echo "SCAN_FAILED"; poweroff -f; }

echo "=== 发起 WPS_PIN 12345670 ==="
wpa_cli -i wlan1 wps_pin "$BSSID" 12345670 2>&1 | head -3
sleep 25

echo "=== STATUS ==="
wpa_cli -i wlan1 status 2>&1 | head -12
echo "=== 拿到的口令（PSK）==="
wpa_cli -i wlan1 get_network 0 psk 2>&1 | head -2
echo "=== supplicant 关键日志 ==="
grep -a -E "WPS: Received M|E-Hash|proved knowledge|WPS: WPA2|WPS: Network|WPS-FAIL|WPS: Registration|EAP-Failure|Key negotiation" /tmp/wpa.log 2>/dev/null | head -40
echo "=== hostapd 关键日志 ==="
grep -a -E "WPS: Received M|E-Hash|proved knowledge|WPS: Registration|WPS: Assign|WPS-FAIL|WPA: Key negotiation|AP-STA-CONNECTED" /tmp/hostapd.log 2>/dev/null | head -40
echo "=== END ==="
sleep 2
poweroff -f
EOF
chmod 755 "$R/init"

# ---- 打包
cd "$R" && find . | cpio -o -H newc --quiet 2>/dev/null | gzip -1 > "$V/initrd.cpio.gz"
echo "initrd: $(du -h "$V/initrd.cpio.gz" | cut -f1)"

# ---- 内核镜像：Debian 的 vmlinuz 是 gzip 压缩的 Image
VML=$(ls "$V"/kern/boot/vmlinuz-*)
case "$(od -An -tx1 -N2 "$VML" | tr -d ' ')" in
  1f8b) gzip -dc "$VML" > "$V/Image" ;;
  *)    cp "$VML" "$V/Image" ;;
esac
echo "Image: $(du -h "$V/Image" | cut -f1)"

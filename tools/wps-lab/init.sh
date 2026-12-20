#!/bin/busybox sh
/bin/busybox --install -s
mount -t proc proc /proc
mount -t sysfs sys /sys
mount -t devtmpfs dev /dev 2>/dev/null
mkdir -p /var/run /dev/shm

echo "=== insmod ==="
depmod -a 6.12.122+deb13-arm64 2>&1 | head -3
modprobe mac80211_hwsim radios=2 2>&1 | head -5
sleep 2

echo "=== 启动 WPS AP (hostapd, AP=registrar) ==="
hostapd -dd /etc/hostapd.conf > /tmp/hostapd.out 2>&1 &
sleep 10
echo "--- hostapd 状态 ---"
grep -a -E "AP-ENABLED|Unable to setup|initialization failed" /tmp/hostapd.out | tail -3

echo "=== AP 侧只登记正确 PIN: 12345670 ==="
hostapd_cli -p /var/run/hostapd -i wlan0 wps_pin any 12345670 2>&1 | head -2

echo "=== 启动客户端 (wpa_supplicant) ==="
wpa_supplicant -B -Dnl80211 -i wlan1 -c /etc/wpa_supplicant.conf -f /tmp/wpa.log -dd > /tmp/wpa.out 2>&1
sleep 3

try_pin() {
  PIN=$1
  echo ""
  echo "############ 试验 PIN=$PIN ############"
  wpa_cli -i wlan1 wps_cancel >/dev/null 2>&1
  # AP 侧重新登记「正确 PIN」（hostapd 每次协商后会消耗掉登记的 PIN）
  hostapd_cli -p /var/run/hostapd -i wlan0 wps_pin any 12345670 >/dev/null 2>&1
  sleep 1
  wpa_cli -i wlan1 disconnect >/dev/null 2>&1
  sleep 2
  wpa_cli -i wlan1 scan >/dev/null 2>&1
  sleep 5
  BSSID=$(wpa_cli -i wlan1 scan_results 2>/dev/null | awk '/WPAForge-Lab/{print $1; exit}')
  echo "目标 BSSID=$BSSID"
  wpa_cli -i wlan1 wps_pin "$BSSID" "$PIN" 2>&1 | head -2
  sleep 28
  echo "--- 结果 ---"
  wpa_cli -i wlan1 status 2>/dev/null | grep -E "wpa_state|key_mgmt|ssid|pairwise_cipher"
  echo "--- 协议层关键行 ---"
  grep -a -E "Received M[0-9]+|Received M2D|proved knowledge|E-Hash|WPS: PIN|Negotiation completed|received EAP-Failure|EAP-Failure|Configuration Error|WPS-FAIL|WPS: Received Credential|Network Key - hexdump" /tmp/wpa.log 2>/dev/null | tail -12
  echo "--- AP 侧关键行 ---"
  grep -a -E "Received M[0-9]+|E-Hash|PIN completed|Negotiation completed|failed|Failed|EAP-Failure" /tmp/hostapd.out 2>/dev/null | tail -10
  echo "--- 停止重试 ---"
  wpa_cli -i wlan1 wps_cancel >/dev/null 2>&1
  wpa_cli -i wlan1 disconnect >/dev/null 2>&1
  echo "--- 落盘凭证 ---"
  grep -a -A4 "network=" /etc/wpa_supplicant.conf 2>/dev/null | grep -E "ssid=|psk=" | head -4
}

try_pin 12345678
try_pin 12345670

echo ""
echo "=== END ==="
sleep 2
poweroff -f

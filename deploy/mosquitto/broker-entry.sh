#!/bin/sh
set -eu
umask 077
test -n "$MQTT_PLATFORM_PASSWORD"
rm -f /mosquitto/data/passwords.new
mosquitto_passwd -b -c /mosquitto/data/passwords.new platform "$MQTT_PLATFORM_PASSWORD"
mosquitto_passwd -b /mosquitto/data/passwords.new health "$MQTT_HEALTH_PASSWORD"
if [ "$MR_ENV" = dev ]; then
  if [ -n "$SIM_ENTRY_PASSWORD" ]; then
    mosquitto_passwd -b /mosquitto/data/passwords.new SIM-CAM-001 "$SIM_ENTRY_PASSWORD"
  fi
  if [ -n "$SIM_EXIT_PASSWORD" ]; then
    mosquitto_passwd -b /mosquitto/data/passwords.new SIM-CAM-002 "$SIM_EXIT_PASSWORD"
  fi
  if [ -f /run/mr-credentials/bulk.txt ]; then
    while read -r serial password; do
      case "$serial" in
        SIM-LOAD-*) mosquitto_passwd -b /mosquitto/data/passwords.new "$serial" "$(printf '%s' "$password" | tr -d '\r')" ;;
      esac
    done < /run/mr-credentials/bulk.txt
  fi
fi
if [ -f /mosquitto/data/cameras.passwd ]; then
  cat /mosquitto/data/cameras.passwd >> /mosquitto/data/passwords.new
fi
mv /mosquitto/data/passwords.new /mosquitto/data/passwords
cp /opt/mr/dev.acl /mosquitto/data/device.acl
chmod 0600 /mosquitto/data/device.acl
chown mosquitto:mosquitto /mosquitto/data /mosquitto/data/passwords /mosquitto/data/device.acl
exec mosquitto -c /opt/mr/mosquitto.conf

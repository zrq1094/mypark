"""Provision one new camera account in the development Mosquitto volume."""
import argparse
import getpass
import re
import shutil
import subprocess

INSTALL = r"""
set -eu
test "$MR_ENV" = dev
umask 077
cd /mosquitto/data
mkdir .camera-lock || exit 2
trap 'rm -f /dev/shm/camera-$$ cameras.next passwords.next; rmdir .camera-lock' EXIT
if grep -q "^$1:" passwords; then
    echo 'This username already exists. No credentials changed.' >&2
    exit 3
fi
IFS= read -r password
printf '%s:%s\n' "$1" "$password" > /dev/shm/camera-$$
unset password
mosquitto_passwd -U /dev/shm/camera-$$
if [ -s cameras.passwd ]; then cat cameras.passwd > cameras.next; fi
cat /dev/shm/camera-$$ >> cameras.next
cat passwords /dev/shm/camera-$$ > passwords.next
chown mosquitto:mosquitto passwords.next
mv cameras.next cameras.passwd
mv passwords.next passwords
kill -HUP 1
"""


def provision(serial, password, container="mr-parking-mosquitto-1"):
    if not re.fullmatch(r"[A-Za-z0-9_-]{1,60}", serial) or serial in ("platform", "health") or serial.startswith("SIM-"):
        raise ValueError("Use a unique non-reserved camera ID")
    if not re.fullmatch(r"[A-Za-z0-9_-]{16,60}", password):
        raise ValueError("Use 16-60 letters, digits, hyphens or underscores")
    docker = ["docker"] if shutil.which("docker") else ["wsl.exe", "-d", "Ubuntu", "-u", "root", "--exec", "docker"]
    subprocess.run(docker + ["exec", "-i", container, "sh", "-c", INSTALL, "add-camera", serial],
                   input=(password + "\n").encode(), check=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    args = parser.parse_args()
    secret = getpass.getpass("New camera password (16-60 characters): ")
    if getpass.getpass("Confirm password: ") != secret:
        raise SystemExit("Passwords differ")
    provision(args.serial, secret)
    print("Camera account created. Configure the camera with this username and password.")

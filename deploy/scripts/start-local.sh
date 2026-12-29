#!/usr/bin/env bash
# WSL side of the Windows launcher. Only emit status codes and local port numbers.
set -euo pipefail
cd -- "$(dirname -- "$0")/../.."
services=(mysql redis mosquitto parking-server parking-admin)
compose=(docker compose -p mr-parking --env-file .env -f deploy/docker-compose.yml
         -f deploy/docker-compose.artifacts.yml --profile app)

fail() { echo "ERROR $1"; exit 1; }
if [[ ${1:-} == hold ]]; then
    # docker wait keeps Ubuntu running until this stack stops. A new launch
    # reuses the previous waiter. No scheduled job or polling daemon needed.
    exec 9>/run/mr-parking-launcher.lock
    flock -n 9 || exit 73
    mapfile -t ids < <("${compose[@]}" ps -q "${services[@]}")
    [[ ${#ids[@]} == ${#services[@]} ]] || exit 1
    docker wait "${ids[@]}" >/dev/null
    exit 0
fi

[[ -s .env ]] || fail ENV
command -v docker >/dev/null || fail DOCKER
if ! docker info >/dev/null 2>&1; then
    timeout 45 systemctl start docker >/dev/null 2>&1 || fail DOCKER
    docker info >/dev/null 2>&1 || fail DOCKER
fi
"${compose[@]}" config --quiet >/dev/null 2>&1 || fail CONFIG
# The daily launcher must not initialize an empty database on another engine.
docker volume inspect mr-parking_mysql-data >/dev/null 2>&1 || fail VOLUME
echo START
if ! result=$("${compose[@]}" up -d --no-build --pull never --no-recreate \
        --wait --wait-timeout 180 "${services[@]}" 2>&1); then
    case "$result" in
        *"already allocated"*|*"address already in use"*) fail PORT ;;
        *"No such image"*|*"pull access denied"*) fail IMAGE ;;
    esac
    for service in "${services[@]}"; do
        id=$("${compose[@]}" ps -aq "$service")
        if [[ -z $id ]] || [[ $(docker inspect -f '{{.State.Health.Status}}' "$id") != healthy ]]; then
            fail "$service"
        fi
    done
    fail COMPOSE
fi
echo HEALTHY
admin=$("${compose[@]}" port parking-admin 80)
backend=$("${compose[@]}" port parking-server 48080)
echo "PORTS ${admin##*:} ${backend##*:}"
server=$("${compose[@]}" ps -q parking-server)
started=$(docker inspect -f '{{.State.StartedAt}}' "$server")
for attempt in 1 2 3 4; do
    # Use only events from this start, without writing application logs to disk.
    if docker logs --since "$started" --tail 3000 "$server" 2>&1 | awk '
        /Parking MQTT subscription active/ { ok=1 }
        /Parking MQTT (connection lost|unavailable)/ { ok=0 }
        END { exit !ok }'; then
        echo SUBSCRIBED
        break
    fi
    sleep 1
done
echo DONE

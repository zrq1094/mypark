#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/../.."

action=${1:-status}
if [[ "$action" == init ]]; then
  mkdir -p deploy/.runtime/mqtt
  exec python3 deploy/scripts/init-dev.py
fi
if [[ ! -f .env ]]; then
  echo 'Run bash deploy/scripts/dev.sh init first.' >&2
  exit 1
fi
while IFS= read -r line; do
  if [[ "$line" =~ ^([A-Z][A-Z0-9_]*)=(.*)$ ]]; then
    key=${BASH_REMATCH[1]}
    value=${BASH_REMATCH[2]%$'\r'}
    value=${value#\'}
    export "$key=${value%\'}"
  fi
done < .env

compose=(docker compose --env-file .env -f deploy/docker-compose.yml)
case "$action" in
  infra) exec "${compose[@]}" up -d --wait mysql redis mosquitto ;;
  stack) exec "${compose[@]}" --profile app up -d --build --wait ;;
  artifacts) exec "${compose[@]}" -f deploy/docker-compose.artifacts.yml --profile app up -d --build --wait ;;
  status) exec "${compose[@]}" --profile app ps ;;
  build)
    mvn -B -f parking-server/pom.xml -pl yudao-server -am -DskipTests package
    cd parking-admin
    export VITE_APP_CAPTCHA_ENABLE="$MR_CAPTCHA_ENABLED" VITE_BASE_URL=''
    corepack pnpm@10.28.0 install --frozen-lockfile
    exec corepack pnpm@10.28.0 build:prod
    ;;
  server) exec java -Duser.timezone=UTC -jar parking-server/yudao-server/target/yudao-server.jar ;;
  admin)
    export VITE_PORT="$ADMIN_PORT" VITE_APP_CAPTCHA_ENABLE="$MR_CAPTCHA_ENABLED" VITE_BASE_URL=''
    export MR_VITE_TARGET="http://127.0.0.1:$BACKEND_PORT"
    cd parking-admin
    exec corepack pnpm@10.28.0 dev --host 127.0.0.1 --strictPort
    ;;
  *) echo 'Available actions: init, infra, stack, artifacts, status, build, server, admin' >&2; exit 2 ;;
esac

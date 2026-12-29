#!/usr/bin/env bash
set -Eeuo pipefail
umask 077
cd "$(dirname "$0")"
die() { echo "$*" >&2; exit 1; }
jar=parking-server/yudao-server/target/yudao-server.jar
web=parking-admin/dist-prod
[[ -f .env && -f deploy/docker-compose.artifacts.yml && -f $jar && -d $web ]] ||
  die '请把 update.sh 放到含 .env 的原部署根目录'
mkdir -p .runtime/updates
exec 9>.runtime/updates/lock
flock -n 9 || die '另一个更新正在运行'
line=$(awk '/^__ARCHIVE__$/{print NR+1;exit}' "$(basename "$0")")
payload() { tail -n "+$line" "$(basename "$0")"; }
[[ $(payload | sha256sum | cut -d' ' -f1) == '@HASH@' ]] || die '更新包损坏，请重新上传'
cmd=(docker)
if (( EUID != 0 )) && ! docker info >/dev/null 2>&1; then
  sudo -v
  cmd=(sudo docker)
fi
dk() { "${cmd[@]}" "$@"; }
dc() { dk compose --env-file .env -f deploy/docker-compose.yml -f deploy/docker-compose.artifacts.yml --profile app "$@"; }
dc config -q
id=$(date +%Y%m%d-%H%M%S)-$$
bak=.runtime/updates/$id
apps=(parking-server parking-admin)
declare -A tags old
for app in "${apps[@]}" mysql redis mosquitto; do
  cid=$(dc ps -q "$app")
  [[ -n $cid && $(dk inspect -f '{{.State.Health.Status}}' "$cid") == healthy ]] || die "$app 未就绪"
  tags[$app]=$(dk inspect -f '{{.Config.Image}}' "$cid")
  old[$app]=$(dk inspect -f '{{.Image}}' "$cid")
done
dbbytes=$(dc exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -Nse "SELECT COALESCE(SUM(data_length+index_length),0) FROM information_schema.tables WHERE table_schema=DATABASE()"')
[[ $dbbytes =~ ^[0-9]+$ ]] || die '无法估算数据库大小'
free=$(df -B1 --output=avail . | tail -1)
(( free > @SIZE@ * 3 + dbbytes + 268435456 )) || die '部署盘可用空间不足，请先扩容或清理'
mkdir -p "$bak/$(dirname "$jar")" "$bak/parking-admin"
echo "正在备份到 $PWD/$bak"
dc exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysqldump --single-transaction --quick --no-tablespaces --set-gtid-purged=OFF --hex-blob -u"$MYSQL_USER" "$MYSQL_DATABASE"' | gzip > "$bak/db.sql.gz.part"
gzip -t "$bak/db.sql.gz.part"
mv "$bak/db.sql.gz.part" "$bak/db.sql.gz"
for app in "${apps[@]}"; do
  dk tag "${old[$app]}" "mr-backup/$app:$id"
  echo "$app ${tags[$app]} ${old[$app]}" >> "$bak/images"
done
stage=$(mktemp -d .runtime/updates/stage.XXXXXXXX)
switch=0
start() {
  dc up -d --no-deps --no-build --pull never --force-recreate --wait --wait-timeout 240 parking-server &&
  dc up -d --no-deps --no-build --pull never --force-recreate --wait --wait-timeout 90 parking-admin
}
finish() {
  result=$?
  trap - EXIT
  set +e
  if (( result != 0 )); then
    echo "更新失败，正在恢复应用。数据库未回灌，备份位于 $bak" >&2
    failed=0
    for path in "$jar" "$web"; do
      if [[ -e $bak/$path ]]; then
        if [[ -e $path ]]; then mv "$path" "$stage/rejected-$(basename "$path")" || failed=1; fi
        mv -T "$bak/$path" "$path" || failed=1
      fi
    done
    for app in "${apps[@]}"; do
      dk tag "${old[$app]}" "${tags[$app]}" || failed=1
    done
    if (( switch )); then start || failed=1; fi
    if (( failed )); then echo '自动恢复未完成，请检查容器和备份' >&2; exit 2; fi
    echo '旧应用已恢复，请核对数据库迁移状态'
  fi
  rm -rf -- "$stage"
  exit "$result"
}
trap finish EXIT
trap 'exit 130' INT TERM HUP
payload | tar -xzf - --no-same-owner -C "$stage"
test -s "$stage/$jar"
test -s "$stage/$web/index.html"
chmod 644 "$stage/$jar"
find "$stage/$web" -type d -exec chmod 755 {} +
find "$stage/$web" -type f -exec chmod 644 {} +
for path in "$jar" "$web"; do
  mv "$path" "$bak/$path"
  mv "$stage/$path" "$path"
done
echo '构建前后端镜像'
dc build parking-server parking-admin
switch=1
start
dc exec -T parking-admin wget -qO- http://parking-server:48080/actuator/health | grep '"status":"UP"' >/dev/null
echo "更新成功，前后端健康检查通过。备份目录 $bak"
exit 0

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
umask 077
jar=parking-server/yudao-server/target/yudao-server.jar
web=parking-admin/dist-prod
out=../update.sh
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
test -s "$web/index.html"
unzip -tq "$jar"
unzip -p "$jar" 'BOOT-INF/lib/yudao-module-parking-[0-9]*.jar' > "$tmp/module.jar"
for migration in database/migrations/V*.sql; do
  unzip -p "$tmp/module.jar" "db/parking/$(basename "$migration")" | cmp - "$migration"
done
if find "$web" "$jar" ! -type f ! -type d | grep .; then exit 1; fi
tar -czf "$tmp/data" "$jar" "$web"
hash=$(sha256sum "$tmp/data" | cut -d' ' -f1)
size=$(du -sb "$jar" "$web" | awk '{s+=$1} END {print s}')
sed -e "s/@HASH@/$hash/" -e "s/@SIZE@/$size/" deploy/scripts/update-header.sh > "$tmp/update.sh"
printf '\n__ARCHIVE__\n' >> "$tmp/update.sh"
cat "$tmp/data" >> "$tmp/update.sh"
cp "$tmp/update.sh" "$out.tmp"
mv -f "$out.tmp" "$out"
sha256sum "$out"

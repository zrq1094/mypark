#!/bin/sh
set -eu

if [ "$MYSQL_DATABASE" != mr_parking ]; then
  echo 'Expected the dedicated mr_parking schema.' >&2
  exit 1
fi
db() {
  MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot --default-character-set=utf8mb4 "$MYSQL_DATABASE" "$@"
}

if [ "$(db -Nse "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()")" != 0 ]; then
  echo 'Initialization only applies to the empty mr_parking schema.' >&2
  exit 1
fi
if [ "$MR_ENV" != dev ] && [ -z "$MR_ADMIN_PASSWORD_HASH" ]; then
  echo 'A custom BCrypt admin password hash is required outside development.' >&2
  exit 1
fi
if [ -n "$MR_ADMIN_PASSWORD_HASH" ]; then
  printf '%s\n' "$MR_ADMIN_PASSWORD_HASH" | grep -Eq '^\$2[aby]\$[0-9]{2}\$[./A-Za-z0-9]{53}$' || {
    echo 'Invalid MR_ADMIN_PASSWORD_HASH.' >&2
    exit 1
  }
fi
for file in /opt/yudao-sql/ruoyi-vue-pro.sql /opt/yudao-sql/quartz.sql; do
  sed '/^DROP TABLE IF EXISTS /d' "$file" | db
done
db -e 'UPDATE system_users SET status=1 WHERE id <> 1;'
db -e "UPDATE system_users SET nickname='停车系统管理员' WHERE id=1;"
db -e 'UPDATE system_tenant SET status=1 WHERE id <> 1;'
db -e "UPDATE system_tenant SET name='展跃智能' WHERE id=1;"
db -e 'UPDATE system_menu SET status=1 WHERE parent_id=0 AND id NOT IN (1,2);'
if [ -n "$MR_ADMIN_PASSWORD_HASH" ]; then
  printf "UPDATE system_users SET password='%s' WHERE id=1;\n" "$MR_ADMIN_PASSWORD_HASH" | db
fi
db -e 'CREATE TABLE mr_bootstrap (id INT PRIMARY KEY); INSERT INTO mr_bootstrap VALUES (1);'

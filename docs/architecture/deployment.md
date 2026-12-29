# MR Parking 部署参考

开发 Compose 默认在本机端口绑定 MySQL 33306、Redis 16379、MQTT 1883、后端 48080 和管理端 48081。MySQL 初始化仅在新卷、专用数据库为空时导入基础框架表；再次启动复用已有卷。

正式环境以独立域名和 HTTPS 443 提供管理后台。反向代理转发 /admin-api/ 和 /infra/ws，保留 WebSocket Upgrade。限制 MySQL、Redis 和后端到内部网络。

生产环境使用 deploy/docker-compose.production.yml 覆盖配置。准备独立的 .env.production，填入 MR_ADMIN_PASSWORD_HASH、MYSQL_ROOT_PASSWORD、MYSQL_PASSWORD、REDIS_PASSWORD、MQTT_PLATFORM_PASSWORD、MQTT_HEALTH_PASSWORD、MQTT_SERVER_NAME、MR_ADMIN_URL、MR_MQTT_AUTH_DIR、MR_MQTT_TLS_DIR 和 MR_HTTPS_TLS_DIR。MQTT 证书目录需要 fullchain.pem、privkey.pem、ca.pem，HTTPS 证书目录需要 fullchain.pem 与 privkey.pem。后端 JVM 应信任 MQTT 证书签发机构。

MQTT 授权目录提供密码哈希文件 passwords 和设备主题规则 device.acl。为 health、platform 和每台设备创建独立账号，ACL 可参考开发规则并按实际身份收敛。内网连接名称需与 MQTT 证书的 DNS 名称相同。生产覆盖配置只对外发布 443 与 8883，强制关闭模拟付款。生产拓扑尚待部署验收。

~~~bash
docker compose --env-file .env.production \
  -f deploy/docker-compose.yml -f deploy/docker-compose.production.yml \
  --profile app up -d --build --wait
~~~

## 数据备份与恢复

- 定期用 mysqldump 对 mr_parking 使用 --single-transaction --routines --triggers 进行备份，并验证备份大小和恢复日志。
- 同步留存停车图片卷及 Broker 的授权配置、证书与设备凭据。涉及私钥的备份应单独加密保存。
- 使用独立的新 MySQL 实例和新数据卷验证恢复。恢复数据库、检查版本及权限数据，确认读写和业务记录后再切换服务。
- 后端日志和图片使用独立卷，生产环境配置轮转及保留周期。

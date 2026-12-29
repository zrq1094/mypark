# 停车管理系统单文件更新

适用已按 deploy/docker-compose.yml 和 deploy/docker-compose.artifacts.yml 部署的 Ubuntu 主机，使用 Docker Compose v2、Bash、flock，要求原来的五个服务健康，基础镜像已经存在。仅使用可信来源的包。更新会短暂中断管理后台和设备消息处理，避开车辆通行高峰。

## 服务器操作

将新版 update.sh 以二进制方式上传至 /home/zy5/park-deploy-20261223/，覆盖同名旧包。不要放到网站公开目录或用文本编辑器保存。上传完毕后执行

```bash
cd ~/park-deploy-20261223 && bash update.sh
```

保持 SSH 在线，按提示输入 sudo 密码。见到“更新成功”后刷新原地址验证登录。脚本校验载荷、检查磁盘余量、备份 MySQL 业务库、保留旧应用镜像和文件，再重建前后端并从前端容器检查后端。保留原 .env、Compose、Nginx、端口、数据库卷和图片卷。不运行初始化。数据库迁移由后端 Flyway 执行。配置文件和图片不会额外复制，仍需日常异机备份。

## 维护与恢复

每次备份在 .runtime/updates/时间戳-进程号 下，含 db.sql.gz、images 清单和成功更新前的旧文件。旧镜像标记为 mr-backup/服务名:时间戳-进程号。备份含敏感业务数据，请限制访问，定期转存并按需清理旧备份和对应镜像。磁盘检查仅为估算，另需留意 Docker 存储空间。

普通失败自动恢复旧应用文件及镜像，已切换则重新启动。若发生断电、强制终止或提示恢复未完成，先检查容器、备份和日志。数据库不会自动还原，避免丢失新增记录。迁移必须向后兼容，涉及破坏性迁移、修改部署配置或基础镜像时另行制定升级方案。请勿重复初始化。

## 开发端制作

先在项目根目录用 JDK 21 在 parking-server 下执行 mvn -B -pl yudao-server -am -DskipTests package，在 parking-admin 下按原环境执行 pnpm build:prod。确认生产配置、前端密钥和 API 地址正确。回项目根目录执行

```bash
bash deploy/scripts/package-update.sh
```

Windows 可用 wsl -e bash deploy/scripts/package-update.sh。脚本需要 unzip、gzip 和 GNU 工具，校验现有 JAR 内的迁移与源码一致，打包现有 JAR 和 dist-prod 到项目上一级的 update.sh，输出整包 SHA-256。脚本不自动编译，发版前必须确认构建产物为本次版本。

# 展跃智能智慧停车收费管理系统

MR Parking 采用 Java 21、Spring Boot 3、基础框架 Vue3 后台、MySQL 8.4、Redis 和 Eclipse Mosquitto。

## Windows 日常启动

双击桌面上的 **启动智慧停车** 快捷方式，或直接运行项目根目录的 `MRParking.exe`。工具在 WSL Ubuntu 内启动现有服务，检查 5 个容器、登录页和后端接口，再打开默认浏览器。若未确认设备订阅，可在「系统管理 → 系统维护 → MQTT 配置」核对连接。窗口自动关闭后服务继续运行，再次双击可重新进入后台。

- 适用于本机已部署的开发环境。保留原有容器和数据，不拉取镜像、不重新构建、不重置账号。后台的 WSL 会话等待本项目容器停止，不设开机自启。
- 启动异常时可查看 `.runtime/start-service.log`。每次启动会覆盖上次记录。命令行使用 `.\MRParking.exe --no-browser` 可跳过启动窗口和浏览器。
- 请将 EXE 留在项目根目录，桌面使用快捷方式。要重新编译工具，运行 `deploy\scripts\build-launcher.cmd`。源码为 `deploy/scripts/ParkingLauncher.cs` 和 `deploy/scripts/start-local.sh`。

## 首次搭建与开发启动

首次克隆后请先运行下方的 `Init` 或 `init`。脚本根据示例生成前端环境文件、后端 `application.yaml` 和数据库初始化 SQL，已有文件会保留。请单独保管这些文件和根目录的 `.env`。恢复已有数据库时，请一并恢复原来的密钥。外部存储、短信、地图和支付等服务需另行配置。

前置依赖为 Docker Compose v2、Java 21、Maven、Node 24 和 Python 3。凭据初始化使用 Python bcrypt。Node 未提供 Corepack 时，可执行 npm install -g corepack。

Windows PowerShell 在本目录执行以下命令。脚本优先使用 Windows Docker，其次使用 WSL2 Ubuntu 内的 Docker。

~~~powershell
python -m pip install bcrypt
.\deploy\scripts\dev.ps1 Init
.\deploy\scripts\dev.ps1 Infra
.\deploy\scripts\dev.ps1 Build
~~~

在另外两个 PowerShell 窗口分别运行后端和管理端。若使用 WSL2 Docker，请在开发期间保留一个 WSL 窗口，避免发行版进入空闲关闭状态。

~~~powershell
.\deploy\scripts\dev.ps1 Server
.\deploy\scripts\dev.ps1 Admin
~~~

Linux 下使用：

~~~bash
python3 -m venv .runtime/dev-python
source .runtime/dev-python/bin/activate
python3 -m pip install bcrypt
bash deploy/scripts/dev.sh init
bash deploy/scripts/dev.sh infra
bash deploy/scripts/dev.sh build
bash deploy/scripts/dev.sh server  # 单独终端
bash deploy/scripts/dev.sh admin   # 单独终端
~~~

- 管理后台 [http://127.0.0.1:48081](http://127.0.0.1:48081)
- OpenAPI [http://127.0.0.1:48080/doc.html](http://127.0.0.1:48080/doc.html)
- 管理员为 admin，租户为展跃智能。初始化生成的密码保存在本目录 .runtime/admin-password.txt，首次创建数据库时写入对应的 BCrypt 哈希。
- 使用 Docker 同时构建并启动后端与管理端可运行 dev.ps1 Stack 或 bash deploy/scripts/dev.sh stack。先停止独立运行的前后端进程，释放本地端口。
- WSL 无法直连构建依赖时，可以先在 Windows 运行 Build，再运行 dev.ps1 Artifacts。Compose 会用已生成的 JAR 和前端产物制作应用镜像。这是当前机器验证过的启动方式。

## 虚拟相机

在本目录安装依赖并启动模拟器。

~~~powershell
python -m pip install -r parking-simulator/requirements.txt
python parking-simulator/simulator.py
~~~

输入 in 湘A12345 和 out 湘A12345 可进行进出场联调。模拟支付在管理端登记。详见 [虚拟停车场联调](docs/business/virtual-flow.md)。

## 部署与测试

- [开发计划](DEVELOPMENT_PLAN.md)
- [开发进度](PROGRESS.md)
- [技术决策](docs/architecture/decisions.md)
- [生产部署参考](docs/architecture/deployment.md)
- [模块架构](docs/architecture/overview.md)
- [数据库结构](docs/database/schema.md)
- [停车接口](docs/api/parking.md)
- [B30 V3.0 MQTT 对接](docs/api/b30-mqtt.md)
- [测试报告](docs/test/acceptance.md)

## 设备 MQTT 配置

使用平台租户（ID 1）的超级管理员进入「系统管理 → 系统维护 → MQTT 配置」。这是所有停车场共用的设备连接，B30 查询使用独立配置。后端容器访问自带 Mosquitto 时填写 `tcp://mosquitto:1883`。生产环境仅支持 `ssl://主机:端口`，证书须受后端信任。

- 测试连接仅验证临时客户端认证。保存时会断开现有连接，使用指定客户端 ID 连接并订阅 `parking/+/up/+`，成功后持久化。请确保目标服务配置好设备身份和主题授权，平台需有下行发布权限。
- 密码留空会沿用相同地址和用户名的密码。更换地址或用户名必须重新输入。恢复默认配置会重新使用部署环境中的连接参数。
- 请单独备份部署环境中的 `MR_MQTT_CONFIG_KEY`。若未设置，Compose 使用 `MQTT_PLATFORM_PASSWORD` 作为后备密钥。轮换加密密钥前先在后台恢复默认配置，否则服务重启时无法解密已保存的连接参数。

## 华夏相机

[华夏 MQTT V1.21 接入与验收](docs/api/huaxia-mqtt.md) 介绍设备建档、账户开通、网络与图片配置。使用外部 MQTT 服务时，平台需同时订阅通用主题和 /device/+/update。

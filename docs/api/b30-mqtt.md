# B30 V3.0 MQTT 对接

MR Parking 和 B30 停车软件分别作为 MQTT 客户端连接 EMQX。MR Parking 发布带签名的查询，B30 从订阅主题收到请求，再通过自己的发布主题返回结果。对接启用后，每个 MR Parking 实例可绑定一个 B30 车场与本系统项目。接口沿用管理端登录、项目授权和对应业务查询权限。

## 配置 B30 停车软件

在 B30 旗舰版打开「系统设置 → 第三方服务」，取得车场的 `ParkKey`、第三方服务 `AppId` 和 `AppSecret`，并启用 MQTT 客户端。MQTT 用户名和密码使用 EMQX 客户端认证信息。给 B30 设置独立的客户端 ID。

| B30 配置项 | MR Parking 对应配置 |
| --- | --- |
| MQTT 订阅主题 | `MR_B30_REQUEST_TOPIC` |
| MQTT 发布主题 | `MR_B30_RESPONSE_TOPIC` |
| 车场编号 | `MR_B30_PARK_KEY` |
| 第三方服务 AppId | `MR_B30_APP_ID` |
| 第三方服务 AppSecret | `MR_B30_APP_SECRET` |

现场主题按车场独立设置，例如 `b30/<park-key>/request` 和 `b30/<park-key>/response`。在 EMQX 中给 MR Parking 账号授权发布请求、订阅回复，给 B30 账号授权订阅请求、发布回复。客户端 ID、Broker 登录账号、B30 应用签名凭据各自独立。

[厂家 B30 参数说明](https://note.szymzh.com/docs/parking/parking-1ffg2vk9h9nlb)

## 配置 MR Parking

在实际启动环境填写以下变量。使用本地开发脚本时填写项目的 `.env`，使用 Docker Compose 时填写该部署的本地环境文件。

```dotenv
MR_B30_ENABLED=true
MR_B30_BROKER_URL=ssl://mqtt.example.com:8883
MR_B30_USERNAME=
MR_B30_PASSWORD=
MR_B30_TENANT_ID=
MR_B30_PROJECT_ID=
MR_B30_PARK_KEY=
MR_B30_APP_ID=
MR_B30_APP_SECRET=
MR_B30_REQUEST_TOPIC=
MR_B30_RESPONSE_TOPIC=
```

`MR_B30_TENANT_ID` 和 `MR_B30_PROJECT_ID` 使用 MR Parking 的数字 ID。MR Parking 通过 JVM 信任库校验证书与域名。连接会在该项目第一次发起查询时建立。一次请求使用唯一的 `Nonce` 和 `RequestId`。只接受回复主题上 `ResultId` 匹配的业务响应，发布及订阅使用 QoS 1，发布消息不保留。[厂家签名规则](https://note.szymzh.com/docs/parking/parking-1fkdh71b8q8er) · [厂家查询接口示例](https://note.szymzh.com/docs/parking/parking-1ffg8ros53h8l)

## 发起查询

使用已登录的 MR Parking 管理端令牌和租户请求头，向以下地址发送 JSON。请求体直接填写 B30 的 `Data` 对象，外层协议字段由后端生成。

```http
POST /admin-api/parking/b30/query/AreaQuery?projectId=3
Content-Type: application/json

{"PageIndex":1,"PageSize":20,"OrderType":0}
```

分页查询缺省使用第 1 页、20 条、升序。`GetLaneStatus` 和 `GetLaneOrder` 传入 `LaneNo`，`GetOrderPrice` 传入厂家请求示例所用的 `orderNo`。成功收到回复时，管理端外层 `code=0`，以 `data.resultCode=200` 判断 B30 业务成功。响应内的金额与其他字段保留厂家格式。

现有入口覆盖区域、岗亭、车道、地感状态、车牌和车辆类型、访客、月租、商家、黑名单、停车订单、车道当前订单、订单费用、支付订单及明细、人工开关闸记录和优惠券查询。进出场、缴费等主动回调按厂家文档使用 HTTP POST，需要单独接收。此入口开放查询类路由。[厂家 V3.0 MQTT 接口目录](https://note.szymzh.com/docs/parking/parking-1ffepq6pgt21o) · [厂家回调配置说明](https://note.szymzh.com/docs/parking/parking-1ffg3n97ngll0)

## 本机缴费联调页

用 Python 3.10 或更新版本安装 `paho-mqtt` 2.x。在启动终端设置 `B30_HOST`（EMQX 域名）、`B30_USER`、`B30_PASSWORD`、`B30_PARK`、`B30_APP` 和 `B30_SECRET` 后，从项目根目录启动。

联调页默认使用 `B30_TRANSPORT=tls` 和 `B30_PORT=8883`。连接本次自建 Broker 时，`B30_HOST` 填自建 Broker 地址，设置 `B30_TRANSPORT=tcp` 和 `B30_PORT=1883`。普通 TCP 无传输加密。MR Parking 管理端的 Java B30 客户端使用 `ssl://` 连接配置。

```powershell
python -m pip install "paho-mqtt>=2,<3"
python .\deploy\scripts\b30-payment-test.py
```

打开 [缴费联调页](http://127.0.0.1:18731/)。查询车道会自动带出当前订单号并查费用。也可单独填订单号查看费用。待确认的通知使用实际收款流水号、实收金额、收款方式和北京时间。页面支持当前车道订单的全额结算，预览与确认时均重新核对车道和费用。B30 出口接收成功后可能联动开闸。[厂家缴费通知接口](https://note.szymzh.com/docs/parking/parking-1ffgpnocqn8gp)

本机按停车场和收款流水号记录发起结果，文件为 `.runtime/b30-payment-notices.sqlite3`。发生超时或回执丢失时，先用原流水号核对 B30 的缴费记录。测试页不会自动重发。

# B30 停车缴费 MQTT 对接说明

适用于第三方系统对接 B30 V3.0 MQTT 的出口车道缴费流程。本文报文使用虚拟停车场、订单、凭据和固定时间戳，供开发调试及签名复算。联调连接信息和实际凭据由部署方另行发放。

## 1. 业务流程

1. 根据出口车道编号调用 `GetLaneOrder`，取得当前待缴订单号和车道待缴金额。
2. 根据订单号调用 `GetOrderPrice` 取得费用。收款前核对车道订单、应收、优惠和最终待缴金额。如果订单或金额已经变化，重新报价。
3. 第三方系统完成收款，后端核对收款凭证及金额，使用同一笔收款的唯一 `PaymentOrderNo` 调用 `PaySuccess`。
4. 收到匹配的 `ResultCode=200` 后登记 B30 已确认缴费。出口场景可能联动开闸，车辆实际通行需独立确认。

以支付渠道确认或线下收款凭证为收款依据。`GetOrderPrice.Data.TotalAmountPaid` 是费用响应字段，实测它可在车道报待缴时已有金额。记录外部收款和 B30 确认两项状态。

## 2. 连接与报文约定

| 项目 | 对接配置 |
| --- | --- |
| Broker | 第三方后端使用部署方提供的 EMQX 域名，MQTT over TLS `8883`，启用 CA 和域名校验。 |
| 第三方发布 | `b30/{ParkKey}/request`，对应 B30 配置的订阅主题。 |
| 第三方订阅 | `b30/{ParkKey}/response`，对应 B30 配置的发布主题。 |
| 消息 | UTF-8 JSON，MQTT 5.0，发布及订阅使用 QoS 1，请求设置 `retain=false`。先订阅并确认成功，再发布请求。 |
| 身份 | MQTT 用户名和密码用于连接 Broker。`AppId` 和 `AppSecret` 用于 B30 应用鉴权，后端持有 `AppSecret` 并生成 `Sign`。 |

主题名称以部署方实际配置为准。B30 侧如使用本机 TCP 转接，第三方系统仍连接 EMQX 的 TLS 端口。

三个接口均使用 `ParkKey`、`AppId`、`TimeStamp`、`Nonce`、`RequestId`、`Sign`、`Route`、`Data` 八个外层字段。`TimeStamp` 为 13 位 Unix 毫秒时间戳的字符串，每次请求生成随机 `Nonce` 和唯一 `RequestId`，保留厂商字段大小写。使用 `ResultId == RequestId` 关联回复，并以 `ResultCode` 判断业务结果。MQTT `PUBACK` 只确认 MQTT 发布状态。

## 3. 查询车道当前订单 `GetLaneOrder`

`Data.LaneNo` 是车道编号，使用字符串。成功后读取 `Data.OrderNo` 和 `Data.ChargeMoney`。部分返回包含 `CouponKey`。收到 `1002` 时结束当前车道的缴费流程。

**请求**

```json
{
  "ParkKey": "DEMO-PARK-001",
  "AppId": "DemoApp01",
  "TimeStamp": "1796956200001",
  "Nonce": "DemoNonce01",
  "RequestId": "demo-pay-flow-01",
  "Sign": "w8rncj2wwyxh8ogliatv4xshlz5gyywwf3fvqgovjj0=",
  "Route": "GetLaneOrder",
  "Data": {
    "LaneNo": "2"
  }
}
```

**成功返回**

```json
{
  "ResultCode": 200,
  "ResultMsg": "获取车道订单信息成功！",
  "ResultId": "demo-pay-flow-01",
  "Data": {
    "OrderNo": "DEMO-PARK-ORDER-001",
    "ChargeMoney": 20,
    "CouponKey": []
  }
}
```

**无待缴车辆返回**

```json
{
  "ResultCode": 1002,
  "ResultMsg": "车道无待缴车辆！",
  "ResultId": "demo-pay-flow-01"
}
```

[厂家车道订单接口](https://note.szymzh.com/docs/parking/parking-1ffgnrr33o18v)

## 4. 查询指定停车订单费用 `GetOrderPrice`

使用上一接口返回的 `OrderNo`，请求的 `Data` 字段名为小写开头的 `orderNo`。下列请求格式已在现场验证。

**请求**

```json
{
  "ParkKey": "DEMO-PARK-001",
  "AppId": "DemoApp01",
  "TimeStamp": "1796956200002",
  "Nonce": "DemoNonce02",
  "RequestId": "demo-pay-flow-02",
  "Sign": "7uodcbg9mtll2uuh0quhk5bvzsmlrghydub+u2ahe8y=",
  "Route": "GetOrderPrice",
  "Data": {
    "orderNo": "DEMO-PARK-ORDER-001"
  }
}
```

**成功返回**

```json
{
  "ResultCode": 200,
  "ResultMsg": "获取指定停车订单的停车费用信息成功！",
  "ResultId": "demo-pay-flow-02",
  "Data": {
    "OrderNo": "DEMO-PARK-ORDER-001",
    "LicensePlateNumber": "粤B00000",
    "EntryTime": "2026-12-11 08:30:00",
    "CalcTime": "2026-12-11 10:29:45",
    "TotalAmountDue": 22,
    "TotalAmountPaid": 20,
    "DiscountAmount": 2,
    "CalcDetail": [
      {
        "AreaNo": "DEMO-AREA-01",
        "AreaName": "外场",
        "StartTime": "2026-12-11 08:30:00",
        "EndTime": "2026-12-11 10:29:45",
        "CalcAmount": 22,
        "DiscountAmount": 2,
        "FreeMinutes": 20,
        "StayMinutes": 119,
        "Remarks": "临时车计费",
        "IsOverTime": 0,
        "IsCarExpire": 0
      }
    ],
    "PlateCouponNos": [
      "DEMO-COUPON-01"
    ]
  }
}
```

金额为元。后端可使用整数分核对及保存金额，发布时按接口要求输出 JSON 数字，最多两位小数。费用响应中的优惠券编号若为字符串，发送缴费通知时应映射为 `{"No":"优惠券编号"}` 对象。

[厂家订单费用接口](https://note.szymzh.com/docs/parking/parking-1ffl84hd3i2ar)

## 5. 通知车辆缴费 `PaySuccess`

**请求**

```json
{
  "ParkKey": "DEMO-PARK-001",
  "AppId": "DemoApp01",
  "TimeStamp": "1796956200003",
  "Nonce": "DemoNonce03",
  "RequestId": "demo-pay-flow-03",
  "Sign": "mvjb7zr0lvso1iz2avd30gso3iveie82ij7xxwi/1pe=",
  "Route": "PaySuccess",
  "Data": {
    "OrderNo": "DEMO-PARK-ORDER-001",
    "TotalAmountDue": 22,
    "TotalAmountPaid": 20,
    "DiscountAmount": 2,
    "PaymentTime": "2026-12-11 10:30:00",
    "PaymentMethod": "79009",
    "PaymentOrderNo": "DEMO-PAY-001",
    "Remarks": "demo receipt",
    "PlateCouponNos": [
      {
        "No": "DEMO-COUPON-01"
      }
    ]
  }
}
```

| 字段 | 取值 |
| --- | --- |
| `OrderNo` | B30 停车订单号。 |
| `TotalAmountDue` | 本次结算应收金额，单位元。 |
| `TotalAmountPaid` | 已核实的本次实收金额，单位元。 |
| `DiscountAmount` | 本次优惠金额，单位元。 |
| `PaymentTime` | 实际收款时间，使用北京时间 `yyyy-MM-dd HH:mm:ss`。 |
| `PaymentMethod` | 按实际渠道映射厂家编码。例如 `79009` 第三方支付、`79001` 线下现金、`79003` 微信支付。 |
| `PaymentOrderNo` | 外部支付订单号或收款流水号。一笔收款固定使用一个唯一编号。 |
| `Remarks` | 备注，可传字符串或 `null`。 |
| `PlateCouponNos` | 已使用的优惠券对象数组，每项包含字符串 `No`。无券传 `[]`。 |

**成功返回**

```json
{
  "ResultCode": 200,
  "ResultMsg": "支付成功！",
  "ResultId": "demo-pay-flow-03"
}
```

超时、断线或结果提示处理中时，将通知标记为待核对。保留原支付流水、停车订单和请求 ID，查询 B30 的缴费记录，结合订单、金额、支付时间和状态核对。核对期间避免重复扣款或以新流水发起同一笔缴费。现有联调页在预览和确认时重新核对车道与费用，并按收款流水防重。

[厂家缴费通知接口](https://note.szymzh.com/docs/parking/parking-1ffgpnocqn8gp) · [支付方式枚举](https://note.szymzh.com/docs/parking/parking-1ffg3e0nicg9r) · [支付订单查询](https://note.szymzh.com/docs/parking/parking-1ffgnv5gdtavg)

## 6. 签名规则

1. 规范化 `Data`。对象键按原始大小写升序排序，使用序号比较（ASCII 键按 ASCII 顺序），跳过值为 `null` 的字段。每个字段写成 `键=值`，以 `&` 拼接。数组先规范化每一项，再按项字符串做序号升序排序，以 `&` 拼接。空字符串保留为 `键=`，空数组的值也是空串。示例 `PlateCouponNos` 规范化后为 `PlateCouponNos=No=DEMO-COUPON-01`。金额签名使用与发送数字对应的十进制文本，避免千分位和科学计数法。
2. 将规范化后的 `Data` 字符串转为小写，用 UTF-8 编码求 MD5，取 32 字符小写十六进制。若整个 `Data` 为 `null`，摘要位置留空，直接使用 `Data=`。
3. 按固定顺序拼接 `AppId={AppId}&Data={摘要}&ParkKey={ParkKey}&TimeStamp={TimeStamp}&Nonce={Nonce}`，再将完整字符串转为小写。`Route`、`RequestId`、`Sign` 无需进入签名串。
4. 将完整签名串和原样的 `AppSecret` 分别用 UTF-8 编码。以 `AppSecret` 为密钥执行 HMAC-SHA256，对摘要字节使用标准 Base64 编码，最后将 Base64 结果转为小写，保留结尾 `=`。发送时保留 JSON 原字段名和原字段值。

### 签名复算示例

本文件的三个请求统一使用演示密钥 `Demo-B30-AppSecret-Only`。以 `GetLaneOrder` 为例，转小写后的 `Data` 串为 `laneno=2`。传入 HMAC-SHA256 的字符串如下。

```text
appid=demoapp01&data=8aa2af8aa684f4c6562a8e71ea73c17b&parkkey=demo-park-001&timestamp=1796956200001&nonce=demononce01
```

| Route | `Data` 的 MD5 | 请求的 `Sign` |
| --- | --- | --- |
| `GetLaneOrder` | `8aa2af8aa684f4c6562a8e71ea73c17b` | `w8rncj2wwyxh8ogliatv4xshlz5gyywwf3fvqgovjj0=` |
| `GetOrderPrice` | `1a48ff1cee42fcd39df7ee4dd342900e` | `7uodcbg9mtll2uuh0quhk5bvzsmlrghydub+u2ahe8y=` |
| `PaySuccess` | `1c41ccf57a3d2fe3d6425aa230e28d7f` | `mvjb7zr0lvso1iz2avd30gso3iveie82ij7xxwi/1pe=` |

`PaySuccess` 转小写后的完整 `Data` 串如下，可用于核对数组展开和字段顺序。

```text
discountamount=2&orderno=demo-park-order-001&paymentmethod=79009&paymentorderno=demo-pay-001&paymenttime=2026-12-11 10:30:00&platecouponnos=no=demo-coupon-01&remarks=demo receipt&totalamountdue=22&totalamountpaid=20
```

[厂家签名规则](https://note.szymzh.com/docs/parking/parking-1fkdh71b8q8er)

## 7. 现场验收状态

- `GetLaneOrder` 已现场验证返回待缴订单和无待缴车辆两种情况。`GetOrderPrice` 已现场验证根据订单号返回费用。
- `PaySuccess` 已模拟验证报文构造、二次核对、订单变更拦截及同流水防重。现场需使用待缴测试车及真实收款凭证，分别核对 B30 缴费记录和出口实际放行。


# 停车管理接口

开发环境 Swagger 入口为 48080 的 /doc.html。管理端统一使用 /admin-api/parking。响应包括 code、msg 和 data，分页数据包括 list 和 total。接口使用基础框架凭据与 tenant-id。

| 功能 | 接口 |
| --- | --- |
| 停车资料 | /project、/area、/lane、/device 下的 /page、/get、/create、/update；另有 /project/options |
| 项目授权 | /grant/list、/grant/change |
| 设备通信 | /device/capabilities、/device/message/page、/device/online-log/page、/device/command/recent、/device/command/send、/device/alarm/recent |
| 车辆管理 | /vehicle/monthly/page、/vehicle/monthly/create、/vehicle/monthly/update、/vehicle/monthly/delete、/vehicle/free/page、/vehicle/blacklist/page、/vehicle/listed/create、/vehicle/listed/update、/vehicle/authorization/create |
| 通行及在场 | /session/page、/session/in-park、/passage/page、/passage/realtime、/passage/workbench、/exception/page |
| 收费 | /billing/rule/page、/billing/rule/create、/billing/calculate、/order/page、/order/get、/payment/page |
| 模拟付款 | /payment/mock-enabled、/payment/mock |
| 车辆图片 | /image/upload、/image/get、/oss/picture |
| OSS 服务 | /oss/list、/oss/save、/oss/delete、/oss/options |
| 运营 | /dashboard/overview、/dashboard/revenue-trend、/dashboard/traffic-trend、/workbench/lanes |

## WebSocket

在 /infra/ws 使用基础框架访问令牌建立连接。发送 parking-subscribe 消息，content 为 JSON 字符串，其中包含 projectId、可选 laneId 与 debug 布尔值。服务端以 parking-subscription 返回订阅结果，在每次发送前再次检查令牌、租户、项目和操作权限。parking-update 只传送事件类型、项目和通道标识，业务详情从经过授权的 HTTP 接口读取。调试订阅权限独立，消息通过有界队列合并发送。

## 模拟付款

/payment/mock 接收 projectId、orderId、amountCents 和唯一 transactionNo。合法请求写入标记为 MOCK 的流水，重复请求返回原付款号。若此时虚拟出口在线，生成虚拟开闸指令。真实支付渠道和对账等待接入。

## 车场地址和经纬度

在停车场管理中选择省、市、区县，再填写街道及门牌号。行政区划来自系统接口 `GET /admin-api/system/area/tree`。表单将地区和详细地址合并为完整车场地址，合计不超过 255 个字符。已有地址无法匹配完整区划时，原文显示在详细地址栏。

经度、纬度各自输入，均可留空。可打开[腾讯地图坐标拾取器](https://lbs.qq.com/getPoint)手动查找坐标。修改坐标不会请求地图服务，也不会覆盖地址。

- 车场新增和编辑接口支持 `address`、`latitude`、`longitude`。经纬度须成对提供，最多 8 位小数。编辑时省略坐标则保留原值，清空时传 `clearCoordinates: true` 且不传经纬度。
- 业务时区保持原值，新车场默认使用 Asia/Shanghai。

## 项目管理

系统管理下的项目列表维护项目资料。项目地址与车场地址共用省、市、区县联动选择和详细地址输入框，保存为完整地址。已有地址无法匹配完整区划时，原文显示在详细地址栏。停车运营下的车场管理继续管理项目内的停车场。项目切换、登录与权限校验沿用原有隔离机制。

- 项目新增、编辑、查询和导出字段为项目名称 `name`、项目联系人 `contactName`、联系人电话 `contactMobile`、项目地址 `address`。名称和联系人必填，编辑时另传项目主键 `id`。接口路径沿用 `/admin-api/system/tenant`。
- 新建项目默认启用，系统初始化项目管理员角色，不自动生成用户或密码。具有项目切换、用户管理权限的管理员可切换项目后单独开通账号。
- 编辑仅修改四项资料。内置系统项目仍受原有编辑和删除保护。旧项目权限配置保留，套餐管理入口已移除。

## 车场归属、区域及车辆类型

- 车场的 `ownerProjectId` 关联项目列表。通过 `GET /admin-api/parking/project/owners` 读取可选项目。拥有项目查询或切换权限的用户可以选择其他启用项目。更改归属不会转移车场数据或更改授权。
- 停车区域 `capacity` 为 0 至 100000 的整数，`areaKind` 为 INNER（内场）或 OUTER（外场）。历史区域初始化为 0、外场，需按实际情况调整。
- `/admin-api/parking/vehicle-type` 下的 list、create、update、delete 分别用于查询、新增、修改和删除。按项目隔离，类型名称唯一，列表接口同时返回分类和允许的代码。临时车 A 到 D 为 3651、3650、3649、3648。月租车 A 到 H 为 3652、3653、3654、3655、3661、3662、3663、3664。免费车、储值车、访客车、超时收费分别为 3656、3657、3658、3660。
- 月租车辆和免费车辆通过 `vehicleTypeId` 关联类型。已使用的类型禁止删除或更换大类。屏显名称为配置项，当前不触发屏显指令。车辆类型可按车场选择已启用的收费规则，未指定使用车场默认规则。月租车有效期内免费，过期按所选规则从入场时间和月卡到期时间中较晚的时间起算。

## 车道开闸设置

在停车运营 → 车场管理 → 车道管理中点击对应车道的「开闸设置」。逐行选择开闸方式并保存，或勾选多个车辆类型，选择方式后点「批量设置」再点「保存全部」。保存只影响当前车道的改动项。

- 自动放行（AUTO）沿用原有流程，仍检查黑名单、车位、入场记录、有效期和费用。未单独设置的类型使用此方式。
- 禁止通行（DENY）不下发开闸指令。手动放行（MANUAL）在通行条件满足后进入待确认状态。
- 收费工作台使用 /project/owners 和 /project/options 按 ownerProjectId 组织项目、车场。/workbench/lanes 的 projectId 为车场 ID，返回启用车道及每条车道最近一条非历史通行记录的 imageId（可空）。有 parking:passage:query 权限时按车场和图片 ID 调用 /image/get，图片为最近抓拍，视频模式见下文。4、8、16 画面按车场分页，双击可放大。
- 收费工作台 → 实时通行记录 → 手动放行。核对车道和车牌后确认。仅支持当前车道最近一条、25 秒内的在线虚拟设备识别记录，超时需重新识别。人工确认重新检查规则与通行条件。收到开闸执行回执和实际过车事件后才确认通行。
- 月租有效期内优先匹配月租绑定的车辆类型，其余按启用的车辆记录匹配，未绑定时按当前有效分类匹配该分类中编号最早的有效类型。月租有效期、免费授权和收费判定独立执行。已有禁止或手动规则的车道不允许脱离识别记录直接模拟开闸。历史补传和华夏识别不会开闸。
- 配置权限 `parking:lane:gate-config`。查询和保存使用 `GET /admin-api/parking/lane/gate/list?laneId=...` 及 `PUT /admin-api/parking/lane/gate/save`，提交 laneId 和 rules，逐项提供 typeId、mode。人工确认使用 `POST /admin-api/parking/lane/gate/approve`，传入 projectId、passageId，要求开闸和通行记录查询权限。

## 出口无入场记录处理

在车道管理的出口车道打开「开闸设置」，可逐车辆类型设置，也可勾选多行后在批量设置中选择「无入场记录」。入口不显示此列。原有开闸方式的禁止通行和手动确认限制仍生效。

- 禁止通行（DENY）为默认值。未配置和已有车道继续使用原拦截行为。
- 自动放行（AUTO）不新增费用。已产生的未付订单仍需结清。
- 最低收费（MINIMUM）按手填元金额收取，保留两位小数，服务端以整数分保存。付款前不会发出开闸指令。
- 最近记录范围（RECENT）以本次出口识别时刻向前查找指定整数分钟，默认 600 分钟，包含范围起点。只取同项目、同车场、同车牌已确认出场的最新非补传记录。按该时刻到本次识别时刻的间隔应用车场费率，沿用免费时长、首 60 分钟、每续 60 分钟及封顶规则。没有匹配记录或缺少收费规则时拦截。
- 规则接口每行增加 noEntryMode、minimumCents 和 recentMinutes。切换模式会清除不相关的参数。无入场记录的待出场会话不填入场车道、入场时间，不增加在场车辆和占用车位。重新计费的起点单独存入 billing_start_at。

### 月租车辆

- 以 `/admin-api/parking/vehicle/monthly` 为前缀。GET `/page` 使用 `projectId`、`pageNo`、`pageSize` 和可选的 `plate`。一条月租返回一行，`plateNo` 由英文逗号分隔，可按任一车牌搜索。
- POST `/create` 和 PUT `/update` 接收 `projectId`、`plates`（1 至 20 个车牌的数组）、`vehicleTypeId`、`startsAt`、`endsAt`、`spaceNo`、`spaceName`、`spaceCount`、`ownerName`、`mobile`、`address`、`dueCents`、`paidCents` 和 `remark`。编辑还需传 `id`，提交的车牌数组整体替换原关联。有效期为左闭右开，同一车场同车牌不能重复登记重叠的有效期。
- 有效期、车位数和金额由本条月租的全部车牌共用。金额按整数分记录，不发起支付。车位数为这条月租允许同时使用月租权益的车辆数。
- DELETE `/delete?projectId=...&id=...` 软删除整条月租，所有关联车牌同时失去该条月租的权益。查询沿用 `parking:vehicle:query`，增删改沿用 `parking:vehicle:write`。

### 一位多车

- 同一车场、同一条有效月租的车牌共享 `spaceCount` 个名额。入口在项目锁内校验占用，生成待入场会话后预留，入场超时取消或实际确认出场后释放。待出场、已付款但未通过的月租车仍占名额，无入场记录的出口会话不占名额。
- 车场设置 → 收费设置 → 一位多车 / 多车位多车。通过项目设置字段 `overflowMode` 保存，新入场生效，已有会话不追溯。
- `DENY` 超额禁止入场；`TEMP`（默认）超额全程按入场锁定的临时车规则收费；`SMART` 智能升降级，按入场时间、会话编号依次补位，补位后占用名额，仅结算入场至补位的费用。补位前离场按实际停留计费。
- 两种计费模式下，超额入场仍校验临时车车道权限与收费规则，缺少规则拒绝入场。智能补位后保留原临停结算规则及出口校验，在场记录标识为月租车（已补位）。

### 月租批量导入

在「车辆管理 → 月租车辆」选择停车场，点击「批量导入」下载 Excel 模板。模板第二页提供示例、停车场时区和可选车辆类型。第一张表每行一条月租，保留表头，车牌号、车辆类型、车位数、开始时间和收费套餐必填。多个车牌在同一格用逗号、换行或空格分隔，最多 20 个。金额单位为元，最多两位小数，支付金额空白按零元登记。例：2027-01-01 00:00:00 至 2027-02-01 00:00:00 表示一月份，结束时刻不含在有效期内。

- GET `/admin-api/parking/vehicle/monthly/import-template?projectId=...` 下载带车辆类型下拉的 xlsx 文件。
- POST `/admin-api/parking/vehicle/monthly/import?projectId=...&preview=true` 使用 multipart/form-data 的 file 字段上传，最多 500 条、2 MB。返回 total、plateCount、imported 和 errors（row 为 Excel 实际行号，message 为原因）。默认只校验。
- 确认时重新提交相同文件，preview=false。服务端重新校验，整批新增，禁止覆盖。文件内同车牌时段重叠、与已启用月租重叠或任一行无效时不写入。写入期间有冲突则整批回滚。
- 两个接口均要求 parking:vehicle:write 及当前停车场授权，车辆类型按租户内名称匹配。文件不指定项目或租户。

### 月租车辆筛选与导出

GET `/admin-api/parking/vehicle/monthly/page` 与导出接口共用筛选条件。plate、ownerName、mobile 支持部分匹配。expiresFrom 和 expiresTo 使用停车场当地时间（yyyy-MM-dd HH:mm:ss），包含起止秒。状态 expiryStatus 按查询时刻判定，NORMAL 剩余超过 30 天，EXPIRING 尚未到期且剩余不超过 30 天，EXPIRED 已到达或超过到期时间。状态与启用标志独立。

在「车辆管理 → 月租车辆」选择停车场，可组合车牌、车主姓名、手机号、到期时间与状态筛选，点击「导出 Excel」。每条月租一行，多个车牌在同一个单元格分行显示。文件包含车主联系方式及住址，请妥善保管。

- GET `/admin-api/parking/vehicle/monthly/export?projectId=...&plate=...`。需要车辆维护权限 `parking:vehicle:write` 和当前停车场授权。筛选条件可选，导出范围为该车场全部匹配记录，不受列表分页限制，排除已删除记录。
- XLSX 前 14 列与导入模板一致，末列为启用状态。有效期按车场时区显示，金额单位为元。导出显示完整有效期及最近一期金额。再次导入须符合单期套餐价格、期限及非重叠校验。

### 月租车收费规则

在「车辆管理 → 月租车收费规则」选择停车场，按月租车分类下的车辆类型设置每个车位的月、季、半年和年套餐总价。各档独立，留空停用，0 表示免费。默认没有预设价格。

- 新增、编辑、批量导入和续费均需选择套餐。选择固定套餐后应付金额为单价乘车位数，多个车牌不重复收费。例：季套餐 268.50 元，2 个车位绑定 3 个车牌，应付 537.00 元。支付金额仍由操作人登记。
- 在停车场时区从开始时间加 1、3、6 或 12 个自然月，目标月份没有对应日期时取月末，结束时刻不包含在内。后台校验金额和期限。调整规则不会追溯更新既有月租，仅编辑备注等资料时保留已登记价格。
- Excel 第 14 列必填，可选月套餐、季套餐、半年套餐、年套餐、自定义。自定义须填写结束时间和整笔应付金额。固定套餐的结束时间及应付金额可留空，填写后必须与当前规则一致。旧版文件需补齐收费套餐列。临时车、超额车及月租到期后的停车计费仍由原收费规则管理。
- `/admin-api/parking/monthly-rate` 下 GET `/list?projectId=...` 查询，PUT `/save` 按停车场及车辆类型整体设置四档分值，POST `/quote` 接收 projectId、vehicleTypeId、months、spaceCount、startsAt，返回 unitCents、dueCents、endsAtMillis。月租保存时用 packageMonths 标记套餐月数，固定档支持 1、3、6、12。0 表示自定义，手动传入 endsAt 和整笔 dueCents，不乘车位数。已有空值表示待选套餐。
- 查询权限为 parking:monthly-rate:query 或 parking:vehicle:write，设置价格要求 parking:monthly-rate:write，试算要求 parking:vehicle:write。所有操作按租户及停车场授权校验。

### 收费流水

GET `/admin-api/parking/payment/page` 按项目及付款时间倒序分页，要求 parking:payment:query 和项目授权。可组合筛选 paymentMethod（CASH 现金、WECHAT 微信、ALIPAY 支付宝、RCB 农商银行、MOCK 模拟支付）与 chargeType（TEMPORARY 临时停车、MONTHLY_RENEWAL 月租续费）。

返回 plateNo。临时停车使用关联订单的车牌号，月租续费使用续费时记录的全部车牌号。plate 支持部分车牌匹配，忽略字母大小写。fromMs 和 toMs 为付款时间的 Unix 毫秒时间戳，可单独传入，包含结束秒。筛选在分页前执行。

月租续费仅展示实收大于零的记录，以登记时间为付款时间，交易编号为 MR- 加续费记录 ID，列表行 ID 取负值，停车订单号为空。未登记方式的历史记录返回空值。收款方式仅用于登记，不触发扣款。

### 月租续费

从月租车辆列表点击「续费」。同一记录的车牌共享一个套餐和到期时间。已配置的原套餐默认选中，可切换。自定义无需设置价格。固定套餐价格在月租车收费规则中设置。历史无套餐记录可通过编辑补选固定套餐，保留原有效期和金额，也可直接续费选择套餐。

- POST `/admin-api/parking/vehicle/monthly/renew-preview` 传入 projectId、id、revision 和 months，选自定义时 months 为 0，试算和提交都要传 customEnd（ISO 8601 时间）及整笔 dueCents。返回原到期时间、续费起算时间、新到期时间、套餐单价和应付金额。时间为毫秒时间戳，金额为分。
- POST `/admin-api/parking/vehicle/monthly/renew` 另传 dueCents、paidCents。实收大于零时管理端要求选择 paymentMethod（CASH、WECHAT、ALIPAY、RCB），兼容旧客户端省略该字段。只登记本次实际收款，不发起外部支付。要求 parking:vehicle:write 和停车场授权。服务端事务内按最新价格复核应付金额，更新版本号并记录续费前后数据。
- 自定义续费可在试算、确认时同时传 customStart 和 customEnd（ISO 8601 时间）。手选开始时间会用指定的起止时间覆盖整条月租，所有车牌共享新期限。原起止时间保留在续费记录与导出文件中。新增、编辑选自定义可修改 startsAt 和 endsAt，编辑不改写已有续费记录。
- 固定套餐及未指定 customStart 的自定义套餐沿用自动起算规则。未到期从原到期时刻开始续费，保留原开始时间。到期或已过期从确认时的服务器时间起算，空档不补。按车场时区加自然月。任何关联车牌与其他月租重叠均拒绝续费。
- 编辑时回传查询记录的 revision，避免旧窗口覆盖最新续费。列表显示最近一期的应付和支付金额。当前续费记录保存在 park_month_renewal。

### 月租车续费记录

- GET `/admin-api/parking/monthly-renewal/page` 需要 `parking:monthly-renewal:query`，分页参数 pageNo、pageSize。按实际续费操作时间、记录编号倒序。
- GET `/admin-api/parking/monthly-renewal/export` 需要 `parking:monthly-renewal:export`，按同样条件导出所有匹配记录为 Excel。
- 两个接口均要求已授权的 projectId。可选 plate 按续费时任一车牌模糊匹配。from 和 to 按停车场当地时间填写，格式为 yyyy-MM-dd HH:mm:ss，包含起止秒。列表金额以分返回，Excel 以元显示。

### 阿里云 OSS 抓拍

1. 系统管理 → 系统维护 → OSS 服务配置，使用 parking:oss:manage 权限。配置服务名称、Bucket、地域 ID（如 cn-hangzhou）、AccessKey ID 和 Secret，启用后保存。仅使用对指定车场抓拍目录有 oss:GetObject 权限的专用 RAM 凭据。地域 ID 也可粘贴阿里云 OSS 的地域域名或 Bucket 域名，例如 https://example.oss-cn-shenzhen.aliyuncs.com，对应 Bucket 为 example，地域为 cn-shenzhen。系统仅提取地域并生成公网 HTTPS 地址，不保存整段 URL。凭据只写，编辑时两项留空保留原值，切换 Bucket 必须重新填写。保存只校验配置格式，未访问云端。
2. 车道管理新增或编辑时选择 OSS 服务。/oss/options 仅返回本租户的 ID、名称、启用状态。ossServiceId 为 0 表示解绑，旧客户端不传保持原值。停用服务将停止读图，仍被车道引用时不能删除。
3. 附加目录一般留空。相机上报 /lot/a.jpg 时，默认读取 lot/a.jpg。若实际对象为 prefix/lot/a.jpg，附加目录填 prefix。避免重复添加目录。配置按车道当前绑定生效，切换服务也影响已有记录的取图。
4. 收费工作台优先读取本地全景图，再读取 OSS 全景图，缺少全景时可用车牌特写。通行、识别及在场列表可按已有图片类型预览。GET /parking/oss/picture 使用 projectId、passageId 及 plate 布尔值，需要 parking:passage:query。后台按租户、授权车场、通行记录和车道查找对象，限制 JPEG/PNG 及 8 MiB。未向浏览器提供密钥、直链或任意对象读取接口。

### 设备 WebRTC 视频播放链接

设备管理新增、编辑共用可选字段 webrtcUrl。设备新增时留空表示未配置，更新时传空字符串清除，省略字段或传 null 保留。支持 webrtc、webrtcs、http、https、ws 和 wss 地址，最长 2048 个字符，不允许内嵌用户名或密码。设备详情按车场授权返回，列表省略该字段。保存链接不发起视频连接。请使用不含长期访问密钥的播放地址。

### 收费工作台视频与抓拍切换

工作台按当前车场、车道选择启用的主相机，未指定主相机时使用同车道排序靠前的启用设备。具有 parking:workbench:query 和 parking:passage:query 权限并获车场授权时，/workbench/lanes 返回所选设备的 webrtcUrl。地址可包含播放参数，勿在日志中输出。

有地址时默认静音播放。每格右上角可单独切换图片或视频。支持 /index/api/webrtc 的 type=play 接口，以及 HTTP(S)、WS(S) FLV 直播流。标准 RTC 接口超时未出帧或连接失败时，按同一服务器、应用和流名尝试 WS-FLV。HTTPS 页面需使用 HTTPS/WSS 地址。没有地址时显示最近抓拍。切换图片、翻页隐藏或离开工作台会释放视频连接。

### 月租车辆与华夏相机名单

`POST /parking/device/hx/monthly-list` 需要车辆写入、设备查询、设备修改及对应项目授权。提交 projectId、deviceId、serial（设备编码）、action、cards（每项含月租 id、revision）及 confirmAll。一次选择一台在线、已获取版本的华夏 MQTT 1.21 相机。返回指令 ID，通过 `GET /parking/device/hx/state?deviceId=...` 的 records 按 commandId 核对回执。发送成功不代表相机已执行。

- LIST_ADD 对应 8.4 listAdd，按月租记录下所有车牌写入 W 类型，使用项目时区。限已启用、未过期月租。共享车位数量不在协议字段中。
- LIST_DELETE 对应 8.5 listDel，按车牌删除，不区分名单类型或有效期。下载、删除每批最多 100 个车牌，单个车牌最长 15 个字符。
- LIST_CLEAR 对应 8.6 listDelAll，要求 cards 为空数组且 confirmAll 为 true。清空相机内包括黑名单在内的全部名单。三种操作都不修改平台月租。

### 2026-12-23 车场、车道和设备编号

- 新增车场时可省略 code，系统随机分配 1000–9999 的四位字符串，更新时保留原编号。查询详情或列表获取实际编号。
- 车道 code 为 1–64 位数字字符串，保留前导零，允许编辑。同一车场内在用车道编号唯一。列表隐藏 OSS，编辑仍可选择 OSS 服务。
- 设备 code 为摄像机 UID，可新增和编辑。华夏协议默认 1.21，ClientID 跟随 UID，保存时自动重新加密原相机密码。修改档案不会变更相机或 Broker 账号，按旧 UID 授权的开闸配置不会自动转移。
- 设备分页 /parking/device/page 返回 laneName，按当前页设备批量查询同租户、同车场的所属车道名称。缺失时页面显示 —。
- 编辑设备可同时修改 projectId、laneId、brand。须有原车场与目标车场权限，通道必须属于目标车场，相机位置不可冲突。华夏和臻识均可选 S100，其他品牌请传 boardType=NONE。设备变更不迁移历史通行、原车道开闸授权和屏显配置。

### 计费和报表单位
管理端使用分钟和元。免费时长、离场宽限为 0–1440 整数分钟，试算及费率金额可填两位小数。规则和试算接口保留原有以 Seconds、Cents 结尾的字段，分别传整数秒和整数分，避免历史价格和支付金额重复换算。首段和续段均按 60 分钟计，日周期为 1440 分钟。多时段仍按当地时刻设置。
进出记录、计费试算、工作台的时长以总分钟展示，最多保留两位小数。Excel 进出记录的停车时长为数值型分钟。报表金额为元，日期时间仍为实际时间。
出口最近记录范围使用 recentMinutes，支持 1–5256000 整数分钟，原 recentHours 字段已替换。

## 臻识自定义 MQTT（文档 v1.26.4）

在设备管理选择「臻识」，绑定车道，设备编号填写原始 SN，消息版本为 1.0。为相机分配独立 Broker 账号，用户名与 SN 相同，按 deploy/mosquitto/dev.acl 限定写入权限。部署新版服务和前端并加载 ACL 后，在相机 Web 端开启默认主题推送，关闭 retained，QoS 0 或 1。

|消息|相机发布主题|
|---|---|
|心跳| `$/device/{sn}/message/up/keep_alive` |
|识别| `device/{sn}/message/up/ivs_result` |
|离线补传| `device/{sn}/message/up/ivs_result_offline` |

主题、报文 sn、存在时的 AlarmInfoPlate.serialno 必须一致。若固件像手册示例一样返回不同序列号，先核对设备配置。车牌使用 PlateResult.license，Base64 解码后优先 UTF-8，兼容 GBK。抓拍使用 full_image_content 和 small_image_content，整包不超过 6 MiB。相机需校时，识别时间取 timeStamp.Timeval.sec。离线主题、未明确在线或延迟超过 25 秒的识别只作历史记录。

### 臻识相机联调顺序

1. 相机订阅 `device/{sn}/message/down/+`，平台订阅 `device/+/message/down/+/reply`。Broker 应按账号限制设备只能读本机指令、写本机回执和指定上行。心跳无回执。下行 QoS 0、非保留、超时不重发。
2. 在设备管理的「更多设置」点击「校验相机时间」。使用 get_device_timestamp 确认双向通信，校验成功后才可操作。先核对接线，gpio_out 的输出编号 0 用于开闸，1 用于关闸，value=2，脉冲 500 ms。软触发使用 ivs_trigger。未实现华夏专有车队模式。
3. 板卡选 S100。页面 RS485-1/2 对应 serial_data 的 serialChannel 0/1。将 S100 十六进制帧还原为字节后 Base64 编码，dataLen 为原始字节数。屏显测试、二维码、临时车及月租车提示复用原有设置。自动提示默认关闭。相机串口回执只代表相机应答。
4. 月租车辆页面选择同项目臻识相机。white_list_operator 按项目时区写入起止时间，need_alarm=0，最多 100 个车牌。按车牌删除和确认清空分离，只有确认清空才允许省略 plate。清空可能影响设备全部名单。平台月租数据不变。使用平台判定放行时请关闭相机本地独立放行，避免绕过共享车位及收费规则。
5. 实机联调后再按 V053 记录车道自动放行启用时间（UTC）。须绑定主相机、完成时间验证、配置车道放行规则和收费方案。未授权时只采集。控制指令使用 VZ_ 前缀，沿用 /parking/device/hx 下的权限及接口。
6. 默认接受 triggerType 1（自动）、8（虚拟线圈）的在线机动车识别进入业务流程。4（软件触发）、离线、过期、无牌等不自动开闸。进出方向取车道。匹配黑名单、月租共享限额、临时收费和人工放行等现有规则。
7. 请确认固件能推送带车牌的 triggerType 67（机动车辆通行事件）。平台只接受待入场或待出场车辆、相同车道和设备、车牌一致且已应答的近期 VZ_OPEN 指令。仅收到 gpio_out 回执、道闸状态或普通识别不会确认进出。若固件不推送 67 或通行事件早于开闸应答，不能完成自动通行确认，需要核对现场报文。真实支付与实车计费需单独验收。

## 芊熠 MQTT 4.23

设备品牌 QY，指令类型前缀 QY_。沿用 /parking/device/hx 下的权限、相机控制、车道控制、名单及 S100 设置接口。VERSION 对应 barrieState 通信校验。放行方式按当前车道设置执行，独立过车输入仍使用 V041 的接线配置。详见[芊熠接入与联调](qianyi-mqtt.md)。

月租接口 POST /parking/device/hx/monthly-list 对芊熠增加 batch（从 0 开始）及 total（所选月租的车牌总数，至多 100），每次提交完整 cards 和对应 revision。服务端按月租 ID、卡内车牌顺序每次选取最多 10 个车牌。上一批 EXECUTED 后再发送下一批。清空需空 cards 及 confirmAll=true，影响全部黑白名单。

## 方控显示语音控制卡

设备管理选择板卡「方控」（FK），适用 20200725 横屏、小竖屏协议的未加密卡。华夏、臻识、芊熠均通过相机 RS485 透明串口发送。在更多设置选择实际接线的串口，出厂地址 100，波特率 9600、无校验、1 位停止位。V043 将板卡型号纳入屏显设置主键，原设置归入 S100。方控首次使用默认关闭自动提示，显示 10 秒，支持单独控制语音开关。

- 使用 0x29 临显四行，行号按顺序，GBK 编码。语音使用 0x22 和厂商附件一的原厂词条、车牌、数字与金额，关闭语音时不发送语音帧。显示与语音按顺序封装在一次串口透传中。0x28 三行二维码仅接受最长 180 字节的 ASCII 链接。
- 仅发送临显、即时语音和手动二维码。不会自动写入固定广告或板卡参数。不适用于全彩、2×8 标准竖屏或已加密卡。业主车、贵宾车使用扩展词条。含词库外自定义中文的句子通过 0xFD 下发，需配套 SYN6658 万能语音模块。
- 启用自动提示需核对主相机绑定与通信验证。相机透传应答不代表屏幕已显示或喇叭已播放。现场核对屏幕型号、串口透传、接线、地址、显示颜色和语音词库。

### 收费工作站手动入场和出场

`POST /parking/lane/gate/manual-plate` 需要工作站查询、设备查询和开闸权限。请求包含 projectId、laneId、deviceId、direction（ENTRY 或 EXIT）、plateNo、vehicleType（AUTO 自动匹配、TEMPORARY 临时车、MONTHLY 月租车、FREE 免费车）及可选 remark（最多 120 字）。车道方向必须与当前在线主相机一致，真实设备需通过本车道下行通信验证。工作站确认放行与相机自动开闸分别校验，无过车信号时不生成实际通过确认。手选类别仅用于核对，不授予权益。

服务端使用当前时间，将来源 WORKBENCH、操作人及备注写入 workbench/manual-plate 消息，按识别事件处理。确定放行同时作为人工车道的确认。返回识别判断，PENDING_ENTRY 和 PENDING_EXIT 仅表示开闸指令已生成，实际通行仍需过车确认。PAYMENT_REQUIRED 需按原流程缴费。请勿在请求超时后自动重发。

手动出场生成开闸指令并提交事务后，已启用的控制卡显示车牌和“一路顺风”，语音开启时按相同顺序播报。该提示不代表继电器执行或车辆实际通过，不依赖自动开闸配置。

### 进出方式与在场车牌提示

- GET /parking/passage/visits 返回 entrySource、exitSource（CAMERA 或 MANUAL，未出场的 exitSource 为空）。手动记录按方向附带 entryOperator、entryRemark、exitOperator、exitRemark。操作人优先显示同租户账号昵称，其次为用户名或操作人编号。
- GET /parking/session/in-park/plates 使用 projectId 和 keyword（2 至 24 位）按在场车辆列表的配对规则查找车牌，按入场时间从近到远返回最多 10 个车牌。使用手动放行权限和项目授权，仅用于原出场表单提示。

### 工作站手动入场与在场补录

工作站手动入场开闸指令提交后，默认显示和播报车牌、类型和“欢迎光临”。

### 车辆类型屏显与语音（V057）

车辆类型新增、编辑和列表接口中，displayName 可选业主车、贵宾车或自定义文字，限制 32 个 GBK 字节。entryVoice 和 exitVoice 分别是入口、出口共用的屏显和播报文字，每项最多 16 字，空字符串恢复默认，更新时省略语音字段保留原值。语音关闭时仅显示。
实时识别和工作台手动入场按识别时间匹配有效月租权益、当前车场车辆档案、租户内同分类首项。放行时按车牌、类型、方向提示语输出，出口未配置时沿用原提示。待确认保留等待提示，收费和拒绝通行优先，不使用自定义放行问候。历史补录不触发设备。

在场车辆页面的“新增入场”需要 parking:session:query、parking:session:create 和对应项目授权。GET /parking/session/manual-entry/options?projectId=... 返回停车区域及可选入口车道。POST /parking/session/manual-entry 接收 projectId、areaId、可选 laneId、plateNo、entryAt（Unix 毫秒）、可选 remark（最多 120 字），返回在场会话 ID。按指定时间核验车辆权益、月租超额及收费规则。同项目同车牌已有未出账的在场或待入场会话时，在同一事务内取消旧会话并以本次填写的时间、区域、车道为准。已存在的无会话 RECOGNIZED_ONLY、NO_CHARGE 出口识别不阻止补录，也不与后补的入场配对。连续有效入场取最后一次，正常自动入场再次识别更新计费起点，不重复下发开闸。拒绝未来时间、待出场或已有订单、与有效出场记录重叠、车位已满、黑名单和无适用临时费率的补录。成功后更新在场列表及进出记录，保留操作人与备注，不触发识别、开闸或声光提示。

### 收费工作站出口收费

工作站返回 passageId、plateColor 和 chargePending。仅当前出口识别、会话和待缴订单一致且待收为正时弹窗。收起只关闭本次提示，取消收费撤销本次待支付余额。出场收费时长按入场至本次计费时刻的完整分钟计算，满 60 分钟换算小时，未记录入场时间不推测停留时长。

POST /parking/workbench/charge 传 projectId、laneId、deviceId、passageId、orderId、plateNo、dueCents、action。需要工作站、订单、设备查询及开闸权限。CASH 需要 parking:workbench:cash，表示已线下收齐当前待收金额，记入现金流水。WAIVE 需要 parking:workbench:waive，待收转为优惠，不产生收款流水。结算和开闸指令入队同事务，未入队则回滚。设备执行失败需核对回执，不能重复收款。REPLAY 按订单重播车牌、已知停车时长和待收金额，不结算或开闸。控制卡须已开启显示和语音。

进出记录返回 releaseMethod、releaseOperator、releaseAt。放行方式与车牌识别来源独立，出口确认需另看现场过车信号。

### 工作台实时通行记录

GET /parking/passage/workbench 接收 projectId、pageNo、pageSize，要求 parking:passage:query 和项目授权。同项目同车牌按写入顺序归并，连续入口或出口取各自最新一条，出口后再次入场开始新一轮。出口更新原行的 exitAt、exitDecision、图片、操作信息，并按最新事件 ID 降序置顶。支持手动新增、工作台放行及实时识别，包含无匹配入场的出口，排除相机历史补传。金额需 parking:order:query。放行审批继续使用 /parking/passage/realtime。

### 相机识别与车道方向（V053，替代 V050）

进出方向始终取当前绑定车道的 park_lane.direction。华夏 inOut 和芊熠 inout 只在 reportedDirection 中留存，不影响识别、计费或放行判断。未授权自动开闸的相机也按车道方向记录。历史错误记录不重放。

在线主相机通过身份和通信验证后，按当前车道方向及车辆类型的开闸设置执行。park_lane.auto_gate_enabled_at 仅保留历史数据。换道后无需额外授权，下发前重新核对租户、项目、当前绑定和车道方向。独立过车输入按实际接线配置。


### 人工开闸成功提示及抓拍（V051）

进出口直接开闸指令收到成功回执后，按原指令领取一次抓拍和提示任务。自动识别、手动入场出场业务、常开、关闸、软触发及失败回执不触发。控制卡启用后显示“人工开闸成功”，语音沿用设备设置。相机确认不代表已检测到闸杆抬起。
华夏发送 capture，按 capReport.whichMsg 与车道、设备、项目匹配，保存随报文上传的图片或 OSS 路径。芊熠和臻识由工作台从播放中的视频取一帧，通过 POST /parking/image/gate-frame 提交，仅允许开闸人向本人成功的直接开闸指令上传一张图。视频不可用时提示失败。
设备更多设置的最近下行记录可查看抓拍。/parking/device/hx/state 返回 captureImageId 或 captureExternal，通过 /parking/image/get 或 /parking/oss/gate-picture 获取，需通行记录查询权限。抓拍独立于通行记录，不产生入场、出场或二次开闸。

### 人工开闸记录（V052）

GET /parking/manual-gate/page，使用 parking:passage:query 和车场授权。projectId、pageNo、pageSize 指定车场和分页。camera 按操作人、车道或相机名称匹配，direction 为 ENTRY 或 EXIT，fromMs、toMs 按操作时间筛选。successfulOnly=true 仅查询成功回执。
运营报表列出真实相机直接人工开闸指令，包含失败和超时。工作台将成功记录与车牌通行记录合并展示最近 30 条，没有车牌也显示。操作时间按方向显示，成功只代表设备应答，不作为车辆通过、入场、出场或计费依据。方向在下发时保存，历史数据由迁移时车道方向回填。操作人和设备名称使用当前档案。图片通过 imageId 或 gatePicture 查询。

### 工作台出口收费取消与队列

POST /parking/workbench/charge 增加 CANCEL。沿用人工收费或免费放行权限以及工作台、订单、设备和开闸权限。校验当前项目、车道、设备、最新识别、车牌、订单、金额和停车状态，仅撤销尚未放行的未付余额。已有入场的会话恢复 IN_PARK，保留入场时间、已缴金额和流水，无入场会话则取消。原收费识别标记 CHARGE_CANCELLED，不再配对为出场。下次出场按原入场重新计算，不产生取消开闸指令。
工作台待收费队列按出口列出当前车辆，弹窗内可切换；收起只隐藏弹窗，不会取消收费或放行。

### S100 出口扫码支付停留
首次待缴提示和收费语音重播共用 0xE1 扫码页，ST=0 表示持续显示，超过 180 秒也不会自动退回。下一辆车、放行或其他新屏显指令会覆盖本页。普通文字提示仍使用控制卡设置的显示秒数。此设置不影响支付有效期。

### S100 余位显示（V058）

在设备管理的更多设置中展开 S100 控制卡，启用「余位显示」并保存。GET 和 POST /admin-api/parking/device/hx/led 使用 vacancyEnabled 布尔字段，默认关闭。配置按租户、车场、车道、设备、序列号和板卡区分，方控不支持此选项。

系统每 3 秒检查一次，余位等于本车场总车位减去已确认入场的在场车辆数，最低为 0。使用已保存的串口和屏地址，按 S100 V2.8 第 24 页发送 0xE3，SF 为 1 时常显，ST 为 0，NUM 为 32 位小端数。关闭时发送 SF 为 0 的指令。相机离线时保留设置，恢复在线且通信验证通过后同步。最近一次相同余位指令已执行时不重复发送。

普通车牌提示结束后恢复余位。收费提示及缴费二维码保留至下一条屏显指令。手动下载的车道二维码优先，重新启用余位可替换。相机透传回执只能确认指令处理情况，实屏效果需现场核对。

### S100 显示亮度与音量（V059）

设备管理 → 更多设置 → S100 控制卡。先保存串口和屏地址，再分别点击「下发亮度」「下发音量」。两项都需要相机在线且已验证下行通信。普通保存、页面加载和重启不会触发调节。音量与语音播报开关独立。

GET /admin-api/parking/device/hx/led/levels 和 POST 同路径使用 deviceId、channelNo、addressNo 查询参数。GET 返回上次提交的参数，按租户、车场、车道、设备、序列号、串口及屏地址区分。没有提交记录时界面以示例值预填。POST 每次提交一项，返回相机指令编号。请在最近下行记录中核对操作和相机反馈。透传成功不能证明板卡已应用参数。

- 亮度 0x0C 提交 brightness（10–100）。
- 音量 0x0D 同时提交 speechVolume（文本播报）和 videoVolume（广告视频），均为 0–100。保持原分时设置时省略 timedEnabled，使用双字节参数。显式关闭传 false。开启传 true，同时提交 startMinute、endMinute（自零点起的分钟数，0–1439）及 timedVolume（0–100）。时段按板卡时钟执行。协议见 S100 485 通用协议 V2.8 第 11 页。

## 车场设置（V061）

- GET `/parking/project/settings?projectId=...` 使用 parking:project:query。PUT 同一路径使用 parking:project:update，单项请求示例 `{"projectId":2,"field":"sameSeconds","value":"3"}`。均校验租户和车场授权。
- releaseDays 默认 90 天，0 关闭。保留原在场记录与计费依据，仅释放容量与月租名额。province 默认湘。cancelAllowed 默认 true。moneyDigits 为工作台最少小数位 0–2，实际非零角分始终保留。
- otherSeconds 默认 5 秒，sameSeconds 默认 3 秒，0 关闭对应过滤。仅过滤同场同牌实时识别。recentEnabled 默认 false，recentHours 默认 24。出口 INHERIT 或无规则时使用车场设置。旧版未保存的 AUTO + DENY 组合等同无规则，启用回查前需确认要求禁止通行的出口已明确保存 DENY。
- debtNotice 默认 false。POST `/parking/vehicle/debt-notice` 使用 parking:vehicle:write，传 projectId 与 plates，返回同场未付订单按车牌汇总的 dueCents。仅提醒，不拦截办理。

### 车场通行开关（V062）

仍通过 /parking/project/settings 按字段保存。黑名单、车道禁行、人工确认及设备授权继续生效。

- militaryAuto 默认 false。按完整号牌识别常见警车、武警和军牌，识别命中按免费车进出。无入场记录时尊重车道明确禁止策略，已有欠费仍须处理。仅识别格式，无法核验身份，可能误识或漏识。
- zeroAuto 默认 true。关闭后，计费结果为零的未付款车辆转工作台确认，确认时重新计算费用。月租、免费和已付款宽限期不变。无记录直接放行不属于计费为零。
- temporaryReentry 默认 true。关闭时拦截已在场或待处理的临时车，保留原会话。开启时沿用旧逻辑，重复入场替换旧会话并取消其未付订单。识别间隔过滤仍优先。
- fullAuto 默认 false。开启后正常入口不再因车场总容量满位被拦截，仍执行车辆权益及月租名额规则，余位最低显示 0。补录入场仍保留原容量检查。

## 无牌车扫码

V063 至 V066 分别保存识别绑定、补齐抓拍引用、增加出口车道码凭据、记录微信交易。已验证且启用的 S100 主相机实时上报无牌车时显示动态码。华夏和芊熠 swtrigger、臻识 SDK 触发 4 也可上报无牌车。软触发本身不放行，历史记录和纯图片回传不参与绑定。

入口动态码 #scan= 对应一次识别，25 秒内有效，后续识别会使旧码失效。首次扫码生成八位字母数字加“无”。真实微信模式下，服务端用微信返回的 code 换取 OpenID，用 AppID 与 OpenID 的组合摘要匹配同项目在场车辆。browser 只参与一次性授权校验。重复扫码不重复开闸。PENDING_ENTRY 和 PENDING_EXIT 仅表示等待放行。

车道扫码接口 /parking/unplated/bind 的 data.binding 返回 laneName。有牌车缴费（source=LANE）从当前出口有效弹窗关联的订单和停车记录读取车道名、入场时间、出口识别时间和停车时长。入口的 scannedAt 为首次绑定时间（V068）。出口的 entryAt、exitAt 按项目时区显示，durationSeconds 按 UTC 时间差计算，不扣除免费时段。出场时间优先取会话确认时间，其次取出口识别时间。无出口识别记录时取查询时间并返回 estimatedExit=true。缺少入场时间时不计算时长。上述展示字段不参与计费和放行。

出口车道码使用 #lane= 随机凭据。旧版只含 laneId 的出口码须重新生成或重新下发，不能凭顺序 ID 查询车辆。优先使用同项目当前微信的在场无牌车。没有在场绑定才取该出口最新有效收费弹窗，核对主相机、方向、识别事件、会话、金额、弹窗时限和订单状态。静态码不会主动开闸。若绑定车辆未触发出口识别，先预估费用，启用微信支付后点击付款才复算并创建订单。未接入支付时请用无牌车动态码走岗亭收费。

### 系统管理 → 系统维护 → 微信扫码与支付

V067 增加 parking:wechat:manage 权限和项目级配置。GET、PUT /admin-api/parking/wechat-config?projectId=项目编号 读取和保存。仅有该权限且被授予项目的管理员可操作。没有单独保存时沿用部署配置，保存后该项目优先，下一次生成二维码、网页授权、下单和支付通知读取新配置。修改扫码地址后请重新下载或下发车道二维码。已下发的码不会自动变更。

- 浏览器测试模式仅在 dev 环境可选。微信授权模式填写完整 HTTPS 页面地址、服务号 AppID 和 AppSecret。网页授权域名应与页面域名一致。
- 使用直连商户时启用微信支付，填写商户号、商户 API 证书序列号、微信支付公钥 ID 和 32 位 API v3 密钥，上传商户私钥 apiclient_key.pem 和微信支付公钥 PEM。项目配置在后台保存后无需另外挂载这两个文件。支付回调使用同域 /admin-api/parking/unplated/notify?projectId=项目编号，反向代理需保留查询参数和签名头。切勿向 HTTP 公网管理页面提交正式凭据。
- 凭据通过项目配置密钥加密保存，仅返回配置状态。请保护并备份 MR_MQTT_CONFIG_KEY。首次覆盖部署配置需重新提供密钥，以后留空保留当前项目已有值。配置修订不一致或有支付正在进行时拒绝保存。旧付款页面需重新扫码。
- 关闭扫码后不再生成新的扫码链接，既有动态码和车道码也不能发起新绑定。保存配置不会主动下发相机控制命令。

### 未使用项目配置时的部署参数与联调

1. 设置 MR_LANE_QR_URL 为 https://停车域名/h5/lane.html，进出口同源。配置服务号网页授权域名及 MR_WECHAT_MP_APP_ID、MR_WECHAT_MP_SECRET。服务端使用 snsapi_base 和一次性 state，授权失败不回退。旧浏览器绑定不能推断微信身份，切换前在场的测试车请由岗亭核对。
2. 仅开发环境 MR_ENV=dev 且两个公众号配置都为空、MR_SCAN_BROWSER_TEST=true 时允许原浏览器身份，手机页标明测试，不能发起微信付款。局域网 48082 仅开放页面和 bind。
3. 微信 JSAPI 直连商户默认关闭。启用前配置支付授权目录 https://停车域名/h5/，指定 MR_WX_PAY_PROJECT 对应单个项目，填写 MR_WX_MERCHANT、MR_WX_SERIAL、MR_WX_PUBLIC_ID、MR_WX_API_V3_KEY。MR_WX_KEY_DIR 指向宿主机受保护目录，包含 apiclient_key.pem、wechatpay_public.pem，容器用户需有只读权限。Compose 叠加 deploy/docker-compose.wechat.yml，启用 MR_WX_PAY_ENABLED=true。密钥不得放入前端、仓库或日志。
4. HTTPS 代理需保留 POST /admin-api/parking/unplated/ 下 bind、pay、status、notify 四个接口及微信回调签名头。微信通知由官方 Java SDK 验签解密，校验商户、应用、交易、付款人及金额。前端只轮询服务端状态。支付时订单已改变的交易在 park_wx_trade 标记 REVIEW，必须人工对账。仅同车道同车辆当前有效识别且符合自动放行规则时尝试开闸，超时后重新识别。上线前需验证真实授权、回调、退款与对账流程。

### 内外场计费（V070）
同一车场的外场入口、内场入口、内场出口、外场出口按车道所属停车区域的 areaKind 区分。内场进出口应绑定同一个 INNER 区域。主相机识别仍遵循车道通行模式、车牌过滤、月租权限和通行确认方式。只在内场开闸回执符合车道设置或收到匹配的实际通过事件后切换计时。没有外场在场记录时不允许直接进内场，未确认离开内场时不能直接结算外场。内场进出不新增停车会话或释放外场车位。进出场配对只看外场，内场识别在识别记录中保留。
- GET /parking/project/inner-settings?projectId=... 返回 ruleId、collectHere 和本项目当前生效的规则列表 rules。
- PUT /parking/project/settings 使用 field=innerRuleId。value 为字符串 "0" 表示关闭（默认），外场连续计费。开启时 value 为本车场启用且生效的规则 ID，同时提交布尔 collectHere。true 表示内场出口收取本段费用，false 表示外场出口合收。设置和规则版本在每次进入内场时固定。
- 开启后，外场只对扣除内场停留后的累计时间应用免费时长、首小时和封顶。分时规则按照实际时段扣除内场停留。每次内场停留单独应用内场规则。内场出口确认后保存进出时间和时长，恢复外场计时。分两次收费时同一停车订单累计收款，外场不重复收取内场已收或已减免部分。原有免费、月租和超额车辆规则继续生效。

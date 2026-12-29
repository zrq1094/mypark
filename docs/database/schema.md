# MR Parking 数据库

MySQL 数据库为 mr_parking，字符集 utf8mb4。基础框架系统及基础设施数据由首次空库初始化脚本建立。Flyway 以版本 0 为基线记录停车模块 V001–V006 的迁移执行情况。首次导入只适用于空库，升级时保留基础数据和已生效的迁移文件，新增下一序号的脚本。

## 数据关系

| 数据 | 主要表 | 约束及作用 |
| --- | --- | --- |
| 项目、区域、通道、设备 | park_project、park_area、park_lane、park_device、park_user_project | 带租户和项目范围的关联，设备序列号与 ClientID 分别唯一 |
| 设备集成 | park_device_brand、park_device_protocol、park_device_capability、park_device_mqtt_config、park_device_online_log、park_device_message、park_device_command、park_device_alarm、park_gate_log | 上行以设备与事件号去重，命令号唯一，执行回执、上下线和实际通行记录分别存储 |
| 车辆及通行 | park_vehicle、park_vehicle_group、park_vehicle_auth、park_month_rate、park_month_card、park_month_renewal、park_month_plate、park_month_access（视图）、park_month_card_order、park_blacklist、park_pass_record、park_session、park_exception | 同项目同一车牌至多一个有效会话，识别和通行确认分开存储。park_session.monthly_overflow 标记本次是否因月租名额已满而按临时车计费 |
| 计费与付款 | park_fee_rule、park_fee_rule_version、park_fee_rule_period、park_order、park_payment、park_refund | 订单关联固定规则版本，付款按租户、渠道和交易号去重，金额为 BIGINT 整数分 |
| 图片 | park_image，park_pass_record 的两个图片引用字段 | 数据库保存元数据及标识，文件保存到独立卷；读写按项目授权 |
| 后续业务 | park_coupon、park_coupon_record、park_shift、park_reconciliation、park_daily_report、park_device_sync_task、park_event_outbox、park_openapi_client | 预留表结构。运营首页通过实时查询生成数据。命令当前使用 park_device_command 持久化和领取 |

数据库及停车进程用 UTC。项目业务日按时区转换，每日统计以换算后的 UTC 起止时间查询。默认项目时区为 Asia/Shanghai。图片不以 Base64 存入数据库。MQTT 日志只保存脱敏 JSON，默认保留 14 天，由定时任务按批清理。

生产迁移前先备份。MySQL DDL 会独立提交。失败时根据 Flyway 日志和数据库实际状态检查迁移，确认修复步骤后再执行下一次迁移。

V024 在 park_month_renewal 上添加租户、项目、续费操作时间和记录编号的联合索引。查询和导出直接读取续费时的车牌、套餐、车位、金额和期限，保留月租删除前的历史记录。

V025 允许 park_month_renewal.unit_cents 为空。套餐月数 0 表示自定义，整笔金额记入 due_cents，不分摊单价。固定套餐的免费单价仍记为 0，历史未选套餐的 package_months 仍为空。

### V034 park_camera_led

每台华夏相机的外接屏设置按 tenant_id、project_id、lane_id、device_id 和串号 serial 联合绑定。未配置默认关闭自动提示。channel_no 为相机串口，address_no 为显示卡地址，voice 控制播报，seconds_on 为界面显示秒数。迁移只创建空表。透传日志使用 park_device_command 的 HX_LED，独立于闸机指令。

### V035 park_device.board_type

板卡独立于相机品牌和型号。默认 NONE。迁移仅把同租户、车场、通道、设备 ID、序列号匹配已有 park_camera_led 配置的非删除华夏设备标为 S100，不改变屏显和语音开关。

### V036 车道 OSS 服务

park_oss_service 按租户管理名称、Bucket、地域、附加目录、加密凭据和启用状态。保留 MR_MQTT_CONFIG_KEY，变更主密钥会导致已有凭据无法解密。park_lane.oss_service_id 默认空，以租户和服务 ID 联合外键绑定。park_pass_record.oss_full_path、oss_plate_path 保存相机上报的对象路径，迁移按租户、车场、设备、事件 ID 从保留的 MQTT 消息补齐。迁移不访问 OSS。

### V037 设备 WebRTC 链接

park_device.webrtc_url 为 VARCHAR(2048)，默认空字符串。既有设备无需重新配置。此字段独立于相机 MQTT 认证和车道 OSS 服务。

### V038 车场与车道编号

park_project 的唯一索引改为 (code, active_key)，所有租户共用四位编号池。有效旧编号仅保留最早一条，其余分配随机空号。已软删除的记录保留原值，不占用编号。park_lane 保留数字编号，其余优先采用记录 ID，遇冲突分配空闲数字。项目、车道和设备的主键及历史外键保持不变。

### V039 出口回溯范围
park_lane_gate_rule.recent_minutes 替代 recent_hours，迁移时乘 60 保留原时长。计费规则、订单和流水的秒数与整数分原值不变。

### V045 补录入场

park_pass_record 的 MANUAL_ENTRY 记录用 manual_area_id、manual_operator_id、manual_remark 保存区域、操作人与备注。补录无相机，device_id 允许为空，未知入口时 lane_id 可为空。historical=1，decision=VEHICLE_ENTERED。对应 park_session 以 IN_PARK 创建，在同一事务内写入。新增 parking:session:create，初始化授予同时具有在场查询和开闸菜单的角色。

### V046 工作站结算

park_desk_release 按原出口识别 passage_id 唯一保存会话、订单、操作人、结算方式、金额、开闸指令及时间。CASH 对应 park_payment 的 CASH 非模拟流水，WAIVE 为全额减免本次待收。新增两个操作权限，初始分配给同时拥有收费工作站、订单查询及开闸菜单的角色。

### V047 芊熠平台出口方向授权

park_camera_lane_control.qy_platform_exit 默认 FALSE。仅在核对出口主相机、序列号、车道及方向后单独启用。允许指定出口按平台方向处理实时识别，无需配置过车输入，不生成虚构过车事件。原 qy_entry_gate_only 仍仅限入口。

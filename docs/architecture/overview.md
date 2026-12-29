# MR Parking 架构

后端为模块化单体。基础框架复用用户、角色、菜单、部门、审计、租户、数据权限、文件、定时任务、代码生成及 OpenAPI。停车资料、计费、会话和运营逻辑位于 yudao-module-parking。设备协议和指令生命周期位于 yudao-module-parking-device。支付抽象与开发模拟实现位于 yudao-module-parking-payment。

~~~mermaid
flowchart LR
  Camera[虚拟相机或通用设备] -->|QoS 1 和设备级 ACL| Broker[Mosquitto]
  Broker --> Worker[设备接入与标准事件]
  Worker --> Ledger[停车会话和收费]
  Ledger --> Database[(MySQL)]
  Worker --> Database
  Payment[开发模拟付款] --> Ledger
  Ledger --> Outgoing[持久化指令]
  Outgoing --> Broker
  Ledger --> Notify[授权 WebSocket]
  Worker --> Notify
  Notify --> UI[运营后台]
  UI -->|基础框架认证 API| Ledger
~~~

设备序列号来自经过 ACL 限定的主题，服务端关联租户、项目和通道。消息在有界工作线程处理，数据库事务成功后才向 Broker 确认。停车项目行锁协调识别与付款，多次提交由设备事件唯一键、有效会话约束和支付流水唯一键处理。

虚拟指令入库后由调度器限时领取。发送后等待设备执行回执，实时道闸命令发生超时或结果未知时停止发送。虚拟通行事件和开闸执行回执分别记录，确认通行后才推进有效会话。

图片接口验证文件格式、尺寸和项目权限。Base64 图片保存在本地，华夏相机的 OSS 相对路径通过车道绑定的阿里云服务读取。现场 OSS、视频接入和离线服务待验证。

# MR Parking 标准设备事件 1.0

通用与虚拟设备发布到 parking/{deviceSn}/up/{channel}。主题分支包括 heartbeat、status、recognition、passage、gate、reply、alarm、image。发送采用 MQTT 3.1.1、QoS 1、非保留消息。

事件包含唯一 eventId、eventType、brand、deviceSn、ISO 8601 UTC occurredAt、historical 布尔值和 data 对象。设备账号对应序列号，匹配到档案后才得出租户、项目、通道和方向。识别数据包含 plateNo、plateColor、confidence 及 vehicleType。COMMAND_REPLY 使用 data.commandId 与 data.status。PASSAGE_CONFIRMED 使用 data.plateNo 与 data.commandId。

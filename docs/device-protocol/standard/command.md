# MR Parking 标准设备指令 1.0

平台配置仅允许开发虚拟相机执行调试指令。可用分支为 down/gate、down/voice、down/led 和 down/capture。下行采用 QoS 1、Retain=false。指令含唯一 commandId、eventId、deviceSn、action、UTC issuedAt、expireSeconds 和 data。虚拟相机按 commandId 幂等执行，过期指令直接丢弃。

分别记录 CREATED、PUBLISHED、ACKNOWLEDGED、EXECUTED、FAILED、TIMEOUT、EXPIRED、CANCELLED。实际通行使用独立事件。现场设备的防砸与联锁由现场硬件负责。

# MR Parking 虚拟相机

在工程根目录中安装依赖并启动两台开发相机。

~~~powershell
python -m pip install -r parking-simulator/requirements.txt
python parking-simulator/simulator.py
~~~

工具实际连接本机 Mosquitto MQTT 3.1.1，使用独立相机认证和 QoS 1。默认处理虚拟道闸指令、发送执行回执，并在带车牌的开闸指令后独立发送虚拟通行事件。加 --manual 可使用 passage 命令手工确认。in、out 用于识别，history 用于历史补传，repeat 用于同一事件重投，delay 用于延迟识别，fail、timeout、normal 切换指令行为，offline、reconnect 断开和恢复相机。

批量验证 Broker 并发连接，先运行 python parking-simulator/simulator.py --bulk 100 --provision 生成独立开发身份，重启项目的 Mosquitto 容器，再运行 python parking-simulator/simulator.py --bulk 100 --duration 60。批量身份可测试连接和心跳上送。只有在后台注册并绑定通道的相机才会进入平台业务处理。

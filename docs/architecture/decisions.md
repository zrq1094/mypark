# 上游版本和部署决策

| 项目 | 固定发行标签 | Git 提交 | 许可证 |
| --- | --- | --- | --- |
| 基础框架 RuoYi-Vue-Pro | v2026.11(jdk17/21) | 2601c832abc997d86879f6901dcaaadd0aa65810 | MIT |
| 基础框架 Vue3 管理端 | v2026.11 | 09932226b1a2350dabbbad4b2e9ea52855a1d86d | MIT |

2026-12-09 核对两个发行标签、归档和许可证。后端为 Spring Boot 3.5.16 和 MyBatis-Plus 3.5.18.1。使用 Java 21 构建和运行，保留同月发布的 Vue3 管理端、Vite 8.2.1 和原始锁文件，安装使用 Node 24 与 pnpm 10.28.0。原始代码、许可证和参考模块随源码保留。

- 上游默认 Maven 反应堆已将商城、通用支付、ERP、CRM、工作流和 IoT 等设为可选。MR Parking 沿用系统与基础设施运行依赖，在首次初始化时停用多余的根菜单。
- Windows 已有进程使用 3306 和 8088。本项目 MySQL 使用 33306，后台使用 48081，开发端口绑定环回网卡。Windows 现有 MySQL 服务无需变更。
- 本机使用 Ubuntu WSL2 运行基础容器，Java 和 Node 进程在 Windows 运行。WSL 软件源及 Docker Hub 直连超时，开发机通过 HTTPS 下载 Docker 依赖和镜像后导入。其他机器可按正常网络路径拉取。
- MySQL、Java 和 JDBC 会话使用 UTC。涉及日期汇总时换算为项目时区，首个项目默认 Asia/Shanghai。

来源

- [后端发行标签](https://github.com/YunaiV/ruoyi-vue-pro/tree/2601c832abc997d86879f6901dcaaadd0aa65810)
- [管理端发行标签](https://github.com/yudaocode/yudao-ui-admin-vue3/tree/09932226b1a2350dabbbad4b2e9ea52855a1d86d)
- [基础框架开发文档](https://doc.iocoder.cn/)

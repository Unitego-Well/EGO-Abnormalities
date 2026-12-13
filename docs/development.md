# 独立开发与档案接口

[返回模组首页](../README.md)

Mod ID `ego_abnormalities`。Minecraft 26.1.2、NeoForge 26.1.2.130、JDK 25。依赖 SeedOfLight 和 GeckoLib，版本见 [gradle.properties](../gradle.properties)。光之种可通过同级源码或 Maven Local 接入。`./gradlew classes test` 校验独立注册，开发入口为 `runClient` 和 `runServer`。

## 档案提供者

内置目录来自原 DataGen 输出，含 85 份档案。通过光之种的 `GatherAbnormalitiesEvent` 交给可选消费者；装备、饰品、收容均非编译依赖。独立运行时注册 85 个目录实体，保留原 `lobecorp` ID。与旧整合项目同装时只提供档案，不重复注册实体。

`GatherWorkProgramsEvent` 单独提供 68 个常规工作方案，沿用档案中的四类工作偏好、产箱数和研究阶段。17 个工具型档案不由此入口产箱。档案声明的 129 张蓝图仍由装备 Mod 提供，档案只记录解锁 ID。没有安装装备时仍能积累研究点、解锁阶段。

`GatherToolProgramsEvent` 发布 17 个工具的使用模式、时限、效果 ID、治疗和研究阶段。效果执行由安装的消费者决定，未安装收容时仅提供规则。

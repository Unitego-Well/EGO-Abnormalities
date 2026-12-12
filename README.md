# EGO-Abnormalities

Mod ID `ego_abnormalities`。Minecraft 26.1.2、NeoForge 26.1.2.130、JDK 25，唯一项目内前置为 SeedOfLight 0.1.0。同级源码或 Maven Local 二选一。`./gradlew classes test` 校验独立注册，开发入口为 `runClient` 和 `runServer`。

内置目录来自原 DataGen 输出，含 85 份档案。通过光之种的 `GatherAbnormalitiesEvent` 交给可选消费者；装备、饰品、收容均非编译依赖。独立运行时注册 83 种目录通用实体及其客户端外观，保留原 `lobecorp` ID。与旧整合项目同装时只提供档案，不重复注册实体。

训练兔兔和憎恶皇后的专属实体、动画与技能仍在旧项目，不能将档案数当作独立实体数量。

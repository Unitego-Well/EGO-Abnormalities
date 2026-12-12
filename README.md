# EGO-Abnormalities

Mod ID `ego_abnormalities`。Minecraft 26.1.2、NeoForge 26.1.2.130、JDK 25，唯一项目内前置为 SeedOfLight 0.1.3。同级源码或 Maven Local 二选一。`./gradlew classes test` 校验独立注册，开发入口为 `runClient` 和 `runServer`。

内置目录来自原 DataGen 输出，含 85 份档案。通过光之种的 `GatherAbnormalitiesEvent` 交给可选消费者；装备、饰品、收容均非编译依赖。独立运行时注册 85 个目录实体，保留原 `lobecorp` ID。与旧整合项目同装时只提供档案，不重复注册实体。

`GatherWorkProgramsEvent` 单独提供 68 个常规工作方案，沿用档案中的四类工作偏好、产箱数和研究阶段。17 个工具型档案不由此入口产箱。档案声明的 129 张蓝图仍由装备 Mod 提供，档案只记录解锁 ID。没有安装装备时仍能积累研究点、解锁阶段。

`GatherToolProgramsEvent` 发布 17 个工具的使用模式、时限、效果 ID、治疗和研究阶段。效果执行由安装的消费者决定，未安装收容时仅提供规则。

工作风险读取目录的计数、出逃标记和四色反击值。实体收到 `WorkIncidentEvent` 后才开启追击，重新收容时撤销，出逃状态随实体保存。除 83 种目录代理外，训练兔兔和憎恶皇后使用 GeckoLib 5.5.3 加载原模型、动画和贴图。训练兔兔受击时触发动作。憎恶皇后在前两次普通致命伤后转阶段，保留 40 刻保护和 `Phase` 存档键，切换癫狂与蛇形外观。独立版已连接待机、移动、攻击与冲锋，未迁入旧宿主的完整技能决策、粒子和台词系统。

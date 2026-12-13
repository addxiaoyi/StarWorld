# StarWorld

人口与公共服务已接入实际城市结算：`/sw society` 查看居民、就业、住房、粮食、服务和诉求；住宅／诊所、真实生活服务、税负及战争影响城市迁移和后续生产。配置、数值与运行语义见[人口与公共设施](docs/society.md)。

城市仓储可通过Supply的 `/supply world-deliver` 交付既有采购单。World将实际扣库与完整交货收据一同提交，同一交货编号继续原请求；Supply承接采购托管、付款、运输与前线消费。公开协议与两端分工见[城市仓储交货](docs/supply-handoff.md)。

持续演化的 Minecraft 文明世界。独立 Maven/Paper 插件，复用 **StarCore 的国家、城市、领土、科技、政策、繁荣、天气、时代和资源服务**，保存自己的地理产业、城市发展、交通、文化与生活状态，不创建第二套国家核心。当前源代码版本为 **1.11.0 开发中**，战场与围城实物补给正在验证。1.10 的第三国过境许可、原子通行费、撤销暂停和退款已通过三国实服验收；1.8双方确认退款、1.7有限道路和水路通道、1.6地区地图、1.5分批市场的对应证据已归档。后续扩展按[开发计划](docs/development-plan.md)持续实施。

**开发分支：** [`codex/complete-development-stages`](https://github.com/addxiaoyi/StarWorld/tree/codex/complete-development-stages)，对应[草稿PR #2](https://github.com/addxiaoyi/StarWorld/pull/2)。当前状态见[开发计划](docs/development-plan.md)和[测试记录](docs/test-results.md)，已完成的历史发行见[1.4交接说明](docs/handoff-1.4.0.md)。

代码仓库：[addxiaoyi/StarWorld](https://github.com/addxiaoyi/StarWorld)。技术基线：Java 21、Paper **1.21.11**，CraftEngine **26.9.1** 为可选内容依赖。2026-11-20 审计固定 StarCore `f769e62799e769a18fe51305b545869a17f80cd1` 和 SenLuo 源码 `cecc87d616a577b8bf3bccaff1d812619e87c59f`；森罗隔离服使用固定生产候选 `3e774d00567deb9cb65eee8da6de8a65254e5b8e`。见 [StarCore 审计](docs/audit-starcore.md) 和 [森罗审计](docs/audit-senluo.md)。

**Folia 仍为兼容规划。** 当前 StarCore 可变服务缺少区域线程安全契约，本版检测 Folia 后明确停用。缺 StarCore 时可独立安装、生成配置和数据库并显示降级原因；城市玩法需要真实 StarCore 国家/城市模块，不会自动建立替代国家。森罗模块或 CE 缺失时保留原版产业、贸易和音符盒演奏；缺失内容或 API 明确停用。

## 构建、安装和升级

```sh
./mvnw -B --no-transfer-progress clean verify
```

Windows 使用 `.\mvnw.cmd -B --no-transfer-progress clean verify`，`JAVA_HOME` 指向 JDK 21。Maven Wrapper 使用 Maven 3.9.11；插件包含 SQLite JDBC，不打包外部核心或森罗实现。

CI 还会执行证据收集器与验收工具的回归测试，本地可运行：

```sh
python -m unittest discover -s tools -p "test_*.py" -v
npm --prefix tools/paper-client test
```

产物为 `target/starworld-1.11.0.jar` 和 `target/starworld-1.11.0-sources.jar`。完整验证证据包和发行 ZIP 只在全部运行套件绑定同一JAR后生成；只安装主插件 JAR，源码包和 `original-*` 不是运行插件。

1. 正常关服，备份整个 `plugins/StarWorld/`。升级时保留数据库和持久配置 ID。
2. 放置插件 JAR，使用 Paper 1.21.11 和审计兼容的 StarCore 启动。
3. 首次生成下表的气候、产业和集成配置及 `starworld.db`。从旧版本升级保留已存在的配置和数据库；新气候配置按需添加，不改变StarCore或StarWorld数据库schema。
4. `/sw status` 查看真实能力；用 StarCore 自身命令建立国家、城市和国家/城市**两层区块领土**。
5. 放置堆肥桶、切石机、高炉，看向六格内本城锚点，执行 `/sw register farm|sawmill|workshop`。先积累粮食，再供应林业和军工。

原有配置 v1 自动备份后迁移 v2；扩展定义单独按版本加载，只补充旧定义里不存在的 ID，管理员已有覆盖优先。数据库做加法式事务迁移，拒绝未知高版本。卸载仅删除 JAR，数据保留；降级恢复对应备份。正式存档不要随意更改生产周期长度。

## 已实现的世界玩法

| 系统 | 当前行为 |
| --- | --- |
| 六类地理 | 山脉、河流、平原、森林、沙漠、雪原；农业/运输/军事属性；地区矿藏/林木/肥力及恢复率 |
| 基础产业 | 肥力→小麦→面包；面包维护+林木→原木→木板；面包维护+矿藏→粗铁→铁锭→箭；新增造纸、食品加工与盾牌 |
| 九类设施 | 农场、林场、工坊、仓库、市场、学院、兵营、水井、厨房；显式锚点登记、三级升级、真实维护成本 |
| 五种文明 | 农耕、工业、商业、尚武、文化；国家统一选择，六周期转型冷却，各产业有取舍 |
| 城市发展 | 六种规划、四种专长；知识、稳定、城市繁荣、军需、发展倾向和有限历史；仓库容量依赖有效且维护过的仓库 |
| 国家发展 | 按当前归属城市的真实结算聚合农业、工业、贸易、军需和文化倾向；五类国家专长有知识/行为门槛与六周期冷却，失去贡献城市会暂停加成 |
| 区域文化 | 有效设施积累本国传统；完成贸易后凭唯一回执交流；地域文化有限影响产业 |
| 十一种事件 | 干旱、暴雪、丰收、洪水、饥荒、资源危机、商业繁荣、文化节庆、边境争端、衰落、复兴；条件/权重/冷却/余波 |
| 交通贸易 | 道路、桥梁、港口、关隘；有限物理通道、第三国许可/撤销/通行费、共享容量、起点赞助维护、实物托管与战争封锁 |
| 生活职业 | 厨师、酿酒师、装饰工匠、乐师；仓库消耗、个人/城市限额、临时产业效果和重启恢复 |
| 国家资源出口 | 配置实物成本兑换已有国家抽象资源分类；outbox、稳定事务 ID、核心持久回执、退避重试 |
| 核心军队战斗 | 已提交真实军需与地形通过公开army_combat贡献点影响有效设施区块的军队伤害 |
| GUI/API | 城市仓储/设施与发展GUI，生活/贸易命令入口；不可变 Future 查询及提交后事件 |
| 地区地图册 | 分页地形、资源、文化与设施；`/sw map` 方位地图和 `/sw districts` 相邻同地形分组；管理者用 `/sw survey` 勘探脚下已加载且本国、本城拥有的区块，每城最多128个地区 |
| 商路调度 | 同端点替代商路、双方确认改道、共享运力瓶颈；改道重计完整运时，原当期占用不退款 |
| 国库实物市场 | 按数量分批购买限价挂牌，实体货物先托管；国家创始人通过核心原子幂等转账付款，确认回执后实际商路交货；双方确认可冻结未交付份额，匹配逆向回执后退货 |
| 长期存档 | 有界无损审计压缩归档、旧报表清理；付款/货物/生活活动的关键去重凭据永久保留 |
| 存储过载 | 单线程 IO 待处理队列上限 256；饱和时 Future 显式失败并沿现有错误路径处理 |
| 经营反馈 | 已声明路线的时间、容量和双方维护物资比较；仅物流完成后有界归集到货数量、精确总额和均价 |
| 在线备份 | 管理员创建经过完整性/schema/SHA-256校验的SQLite一致快照，原子发布到备份目录，保护主库/WAL/SHM和路径别名 |
| 公共工程 | 三种城市专属公共工程，受真实设施、地形、规划、文明、知识和文化约束，真实支付起建/施工/维护材料，完工后下一期才产生专业倍率 |
| 灾害治理 | 六种有真实成本的旱灾/洪灾/饥荒方案，次期缓解与有总预算的稳定/繁荣/可再生资源恢复；毁损或失地暂停，不追赶离线周期 |
| 城市生活需求 | 宴会、家具公共空间和节庆只认可需求发起后的真实已提交凭据；事务扣料、奖励和全局唯一凭据认领可跨重启恢复 |

运输路径可在首笔交易前绑定有限物理通道，逐格复核道路/水路和沿途双层领土；未绑定路线只证明声明节点。兵营实际消耗箭形成军需；当前或前一周期的有效供给通过核心公开扩展点提供最多30%军需增伤、20%额外地形减伤，只限有效设施区块。核心取贡献者最高伤害，其他插件可覆盖减伤；不修改真人PVP或核心军队补给。见[战斗联动](docs/combat.md)。城市繁荣为本地属性，不重复写无幂等回执的国家繁荣。

默认五分钟一周期，停服和未加载区块不补发。产业需要维护和投入，注销登记不刷新矿藏。设施损坏、区块卸载、城市/国家丢领或转国会停产。水井默认要求空炼药锅；露天淋雨变为装水炼药锅后不再匹配锚点，可建遮雨顶保持方块类型。失去资源地会切断原料；战争可暂停商路，军工城市需要粮食与材料补给。

1.0 将公共工程、真实生活需求、贸易战争与灾害进口接成持续世界循环；各系统保留独立状态并在真实城市结算事务内联动。1.1 增加降低上限后的文化分期结转、交易积压公平派发、受限商路恢复操作及停服任务终态。1.2 增加逐世界天气对农田/矿井的产业倍率和付费灌溉韧性。1.3 增加有界地区勘探，纸张成本、城市/国家领土核验和128地区上限共同约束发现范围。1.4 将存储任务和生产批次控制在固定上界内，并按当前城市归属隔离设施与地区视图。详见[地区地图册](docs/geography.md)、[长期世界与恢复治理](docs/lifecycle.md)和[逐世界气候](docs/climate.md)。

## 常用命令

```text
/sw menu|develop|status|stock|buildings|development|history|culture|nation
/sw atlas|map|districts|regions|survey|climate|market-menu|disaster-menu|governance
/sw disaster options|respond <策略ID> <requestUUID>|status [页]|history [页]
/sw works options|start <工程ID> <requestUUID>|status [页]|history [页]
/sw civic options|request <需求ID> <requestUUID>|complete <requestUUID>|status [页]|history [页]
/sw market help
/sw register <设施ID>
/sw deposit|withdraw <物品ID> <1–2304>
/sw upgrade|remove <设施UUID>
/sw civilization <agrarian|industrial|mercantile|martial|scholarly>
/sw plan <balanced|agriculture|industry|commerce|culture|military>
/sw specialty <granary|arsenal|woodworking|gastronomy>
/sw nation-development
/sw national-specialty <agriculture|industry|commerce|military|culture>
/sw node|route|trade|demand help
/sw supply draft <路线UUID> <army|siege> <目标UUID> <每批点数> <最多批数> <间隔周期> <核心补给线UUID>
/sw supply confirm|cancel|show <计划UUID> · list [页码] · target <army|siege> <目标UUID>
/sw profession <chef|brewer|artisan|musician>
/sw feast <community|cookery|tavern>
/sw decoration <register|list|remove UUID>
/sw concert <start|list|note UUID 音高|finish UUID|cancel UUID>
/sw export <契约ID> <批数>
/sw outbox
/sw market quote <挂牌UUID> <正向商路UUID> [数量] · buy-quote <报价UUID>
/sw route transit <商路UUID>
/sw route transit-propose <商路UUID> <每件通行费> <小时1–720>
/sw route transit-approve <许可草案UUID> · transit-revoke <商路UUID> <当前版本>
/sw market refund <购买UUID> · refunds [页码]
/sw market refund-accept|refund-cancel|refund-retry <退款申请UUID>
```

`starworld.use` 默认所有玩家。设施、公共仓库、规划、贸易及有成本的生活活动需要城市管理权限；全国文明和国家专长还需 StarCore 国家创始人。`starworld.admin` 默认 OP，可覆盖管理权限，但不能证明无效领土/锚点有效。管理员可用：

```text
/sw event <事件ID>
/sw pending
/sw resolve <物品凭据UUID> <credit|discard>
/sw outbox <retry|cancel> <事务ID>
/sw maintenance backup <文件名>
```

背包存档与 SQLite 没有共同事务，异常遗留凭据必须核对。`resolve credit` 只向城市库存记账一次，`discard` 只确认；活跃操作不能人工处理。已发送国家 outbox 可能在核心提交，不能直接退款；按原事务回执恢复。见[架构](docs/architecture.md)和[国家事务](docs/core-extension.md)。

## 配置与森罗内容

| 文件 | 内容 |
| --- | --- |
| [config.yml](src/main/resources/config.yml) | 周期、批量、设施和库存上限 |
| [definitions.yml](src/main/resources/definitions.yml) | 六地形、基础文明、产业、事件 |
| [evolution.yml](src/main/resources/evolution.yml) | 加法式设施/配方/文明/事件，规划、专长和条件 |
| [logistics.yml](src/main/resources/logistics.yml) | 节点、成本、容量、运输和批量限制 |
| [military.yml](src/main/resources/military.yml) | 战场/围城逐批实物预算、批次和循环限额；需要[Core公开回执候选](upstream/starcore/README.md) |
| [exports.yml](src/main/resources/exports.yml) | 国家资源出口契约及有效设施要求 |
| [life.yml示例](examples/life.yml) | 首次由完整默认值生成；职业、宴会、家具、乐器、限额及效果 |
| [market.yml示例](examples/market.yml) | 首次生成；实物商品白名单、挂牌与购买数量/价格限制、未完成购买上限、付款批量与挂牌期限 |
| [disaster-response.yml](src/main/resources/disaster-response.yml) | 六种救灾策略、真实成本、恢复总预算、期限和有效设施要求 |
| [public-works.yml](src/main/resources/public-works.yml) | 公共工程的设施和发展门槛、分期成本、运行维护和产业倍率；见[公共工程](docs/public-works.md) |
| [civic-needs.yml](src/main/resources/civic-needs.yml) | 生活需求的实际凭据、仓库材料、有效期及有限奖励；见[城市生活需求](docs/civic-needs.md) |
| [climate.yml](src/main/resources/climate.yml) | 逐世界天气倍率范围、农业韧性和精确科技/配方映射；见[逐世界气候](docs/climate.md) |

自定义物品须为真实 CE ID；未知/未加载 ID 不静默替换。Cookery 菜肴和 Tavern 饮品以实际入库商品参与宴会，不用提交前事件刷奖励。Deco 通过公共 CE 家具 API 对登记 UUID 逐期复核。MusicPlus 没有公开完成 API；`/sw concert` 是 StarWorld 自己控制的现场演奏，可用真实森罗乐器，不自动奖励 `/kmusic`。见[生活联动](docs/life-integrations.md)、[森罗配方示例](examples/senluo-recipes.yml)。

## 文档与验证证据

[需求映射](docs/requirements.md) · [架构](docs/architecture.md) · [Java API](docs/API.md) · [玩法验收](docs/gameplay.md) · [地区地图册](docs/geography.md) · [逐世界气候](docs/climate.md) · [交通贸易](docs/logistics.md) · [国库实物市场](docs/market.md) · [国家服务](docs/core-extension.md) · [战斗联动](docs/combat.md) · [生活联动](docs/life-integrations.md) · [森罗实服验收](docs/senluo-acceptance.md) · [存档维护](docs/storage-maintenance.md) · [千城基线](docs/scale.md) · [测试结果](docs/test-results.md) · [1.2验收状态](docs/evidence/1.2-acceptance-status.md) · [后续边界](docs/roadmap.md)

已冻结的1.5构建通过 **493项Java / 54套件、73项Python、21项Node**，失败、错误与跳过均为0；千城SQLite和覆盖率报告已生成。同一JAR通过 **25阶段Paper进阶/分批购买与6阶段真实1.4市场升级**，五次启动均正常停服。主JAR SHA-256：`7bc7f174632de063d95f5e4fc85fdff7cf6d673d9839db306c5e93a553d22f26`。范围与限制见[测试记录](docs/test-results.md)。

1.5完整发行及roadmap后续扩展仍在推进。历史1.4的217阶段、独立安装和发行包证据保留于[历史报告](docs/history/test-results-1.4.0.md)；已验证的二进制交付件保存在`runtime/releases/1.4.0`。依赖、世界和原始日志位于忽略的`runtime/`，第三方插件与玩家数据库不进入源码交付。

生成完整交付包前，先运行以下命令；各参数必须指向同一最终 JAR 的实际完整通过目录：

```sh
python tools/package-evidence.py --expansion-dir <扩展目录> --civic-dir <森罗及城市需求目录> --baseline-dir <基础目录> --progression-dir <进阶目录> --upgrade-dir <0.5到1.4升级目录> --border-dir <边境目录> --operations-dir <经营目录> --disaster-dir <救灾目录> --works-dir <连续世界目录> --smoke-dir <独立安装目录> --lifecycle-source-dir <1.0生活源运行目录> --lifecycle-dir <1.4生活结转运行目录> --lifecycle-logistics-dir <1.4商路恢复运行目录> --storage-dir <1.4存储压力运行目录>
```

1.1 还需传入 --lifecycle-source-dir、--lifecycle-dir 和 --lifecycle-logistics-dir。1.5还需传入 --market-upgrade-dir 指向真实1.4市场升级证据。1.4及以后还需传入 --storage-dir，指向包含 60 秒压力验收 `evidence.json` 的目录。除 `--smoke-dir` 指向独立安装服务端根目录外，各参数均指向包含 `evidence.json` 的证据文件夹。先追加 `--check-only` 校验，通过后移除该标志生成证据ZIP，再运行 `pwsh -File tools/package-release.ps1`。脚本会核对单测、规模报告、版本对应的实服流程、生命周期和存储压力证据、无依赖启动、JAR、源码与证据清单的 SHA-256，拒绝缺失、失败或其他构建的证据。

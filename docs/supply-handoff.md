# 城市仓储交货到StarSupply

## 2026-12-08 16:51 UTC 三仓构建交接

- StarCore Boss 实体现在按当前阶段应用攻击伤害倍率；StarSupply 与 StarWorld 城市交货源码保持本轮现状。
- Core Java 21 离线 `./mvnw install` 于 **16:54:44 UTC** 成功并编译 **2,546** 个主源码；Supply `./mvnw package` 于 **16:54:54 UTC** 成功；World `./mvnw package` 于 **16:54:55 UTC** 成功。测试未编译/运行；Core Spotless、JaCoCo、离线 CycloneDX 跳过；Shade 保留既有 MANIFEST 重叠提示。
- 当前只有源码与构建证据；Boss/Paper/Folia 行为、跨仓交货中断恢复、SQL/MySQL、多实例及前线消费仍需验收，T26 未完成。

## 2026-12-08 16:45 UTC 三仓构建交接

- StarCore 接入活跃 Boss 阶段定时检查、伤害后的即时检查与阶段变化实体同步；StarSupply 和 StarWorld 城市交货源码保持本轮现状。
- Core Java 21 离线 `./mvnw install` 于 **16:45:42 UTC** 成功，编译 **2,546** 个主源码；Supply `./mvnw package` 于 **16:46:01 UTC** 成功；World `./mvnw package` 于 **16:46:54 UTC** 成功。测试未编译/运行；Core Spotless、JaCoCo 与离线 CycloneDX 跳过；Shade 保留既有 MANIFEST 重叠提示。
- 三仓差异格式检查通过。Boss/Paper/Folia 行为、跨仓交货与中断续办、SQL/MySQL、多实例和进程恢复仍需实际验收；T26 全阶段未完成。

## 2026-12-08 16:23 UTC Core 构建交接

- StarCore 更新 Boss 伤害事件去重与 Cooking 完成状态恢复；StarSupply 和 StarWorld 城市交货源码继续保持现状。
- Core Java 21 离线 `./mvnw install` 于 **16:23:49 UTC** 成功，编译 **2,546** 个主源码；测试未编译/运行，Spotless、JaCoCo 与离线 CycloneDX 跳过。
- 跨仓交货行为、Paper/Folia、SQL/MySQL、多实例与进程恢复继续运行验收；T26 全阶段仍在开发中。

## 2026-12-08 15:33 UTC 跨仓构建交接

- 本轮 StarCore Boss 实战事件在 Core 仓接线；StarSupply 与 StarWorld 的城市采购交货代码保持既有状态。
- Core Java 21 离线 `install` 于 **15:30:46 UTC** 成功并编译 **2,546** 个主源码；Supply 离线 `package` 于 **15:31:08 UTC** 成功；StarWorld 离线 `package` 于 **15:32:16 UTC** 成功。测试未编译/运行；Shade 保留既有 MANIFEST 重叠提示。
- Paper 组合、真实城市权限、跨插件中断续办和前线物资消费仍按原范围验证；T26 全阶段继续开发中。

## 2026-12-08 15:01 UTC 交接补充

- `SupplyHandoffStore` 在既有 SQLite 事务中按 `purchase_id` 检查已提交交货；同一采购单已有城市交货时继续原 `operationId`，避免换交货编号再次扣减城市库存。
- StarWorld Java 21 离线 `package` 于 **15:01:34 UTC** 成功，编译 **100** 个主源码，测试未编译/运行。Paper 组合、真实城市管理员权限、跨插件中断续办和前线消费仍需实际环境确认。

World提供与Supply对齐的公开交货协议。Supply玩家命令 `/supply world-deliver <采购UUID> <城市UUID> <minecraft:物品ID> <交货UUID>` 发起原采购的真实城市物资交付；Supply负责采购、仓库距离、贸易关系、物资映射、收货托管与付款，World负责城市来源权限与扣库。

```java
record SupplyHandoff(UUID operationId, UUID actor, UUID cityId, UUID nationId,
                     UUID purchaseId, String supplyDepotId, String itemId,
                     int itemCount, long committedAt) {}

CompletableFuture<SupplyHandoff> handoffToSupply(
    UUID operationId, UUID actor, UUID cityId, UUID expectedNationId,
    UUID purchaseId, String supplyDepotId, String itemId, int itemCount);
CompletableFuture<Optional<SupplyHandoff>> supplyHandoff(UUID operationId);
```

以上类型和方法位于 `dev.starworld.api.StarWorldApi`，服务保持通过Bukkit ServicesManager注册。World优先查找该交货编号的持久化收据并比较玩家、城市、预期国家、采购、仓库、物品与数量。匹配的已提交交货直接恢复原结果，后续权限或国家变化保留原交货事实。

首次交货由Paper线程读取StarCore当前城市与国家、城市管理权限。沿用World管理员权限，普通交货人须具备真实城市管理权限。物料须为能够由普通ID完整还原的 `minecraft:` 物品，数量为正，按原物品最大堆叠占用最多36格。随后存储事务再次确认登记城市的有效国家、足量库存，以同一事务保存扣库及完整收据。相同编号并发续办在该事务内恢复同一条收据。

World提交后物资属于该交货，Supply确认后进入其原采购托管和付款，再由既有运输及前线扣减流程使用。该入口与World原有直供Core军需计划共用城市库存，两种交付均从其实际来源库存扣除。World侧只执行自己的交货扣库，最终军事效果沿Supply消费计算。

城市库存按 FIFO 保存可追溯来源批次。完成的跨城路线将货物记为本次交付的 World 路线订单来源；货物经多条路线流转时，来源表示最后一次向该城市交货的路线，不累计完整路线谱系。来源不明的旧库存、普通入库及常规补充记为未归属。玩家取货、Supply 城市交货和路线托管均从这些批次分配实际数量，取消或退款时恢复同一来源。城市来源和交货收据在 World 同一事务提交，`StockSource` 返回各路线 UUID 与对应件数；历史库存会在迁移时按现有总量建立未归属批次，不补造路线。重复提交已完成路线时，World 按持久路线货物原始数量识别原结果，即使来源批次已部分或全部被领用。

`committedAt` 为World提交时的毫秒时间。持久化表 `supply_handoff` 保存完整请求和时间；查询只读取该原事实。机器、蓝图、自定义组件物品与Genesis模拟资产继续使用各自实际资产流程。

2026-12-08 10:35:49 UTC，Java21离线生产编译通过，覆盖96个主源码文件，包含World端具体实现；新增存储类格式检查及限定差异检查通过。Paper组合运行仍需实际验证城市管理员交货、重复续办、两端提交间服务中断、原采购付款与前线物资消费的最终交互。

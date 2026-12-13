# StarWorld 1.10.0 第三国过境验收

提交de12397的[CI #61](https://github.com/addxiaoyi/StarWorld/actions/runs/45628919500)成功，日志确认566项Java、81项Python、26项Node全部通过，见[CI索引](evidence/ci/1.10.0-20261125.json)。

2026-11-25，第三国精确通道许可、版本撤销、原子通行费及完整退款通过增量验收。同一JAR通过54个真实Paper阶段、11次正常启动/停服。战场补给、上游生产归因、Folia及长期灾备等[后续扩展](development-plan.md)继续实施，本轮未生成完整发行ZIP。

| 验证 | 结果 | 证据 |
| --- | --- | --- |
| Java完整构建 | 566项、66套件，0失败/错误/跳过 | [单元证据](evidence/unit-tests.json) |
| Python验收/打包工具 | 81项通过 | runtime/logs/transit110-python-r2.log |
| Node验收工具 | 26项通过 | runtime/logs/transit110-node.log |
| Paper三国过境 | 20/20阶段，三次启停、九份客户端日志 | [过境证据](evidence/transit-acceptance.json) |
| Paper关税回归 | 15/15阶段，三次启停 | [关税证据](evidence/market-tax-acceptance.json) |
| Paper零税退款回归 | 13/13阶段，三次启停 | [退款证据](evidence/market-refund-acceptance.json) |
| 真实1.4→1.10迁移 | 6/6阶段，两次启停 | [迁移证据](evidence/market-upgrade-acceptance.json) |
| 千城SQLite | 1,000城、2,000设施、3,000结算，重启1,000城无重复 | [规模基线](scale.md) |

主JAR SHA-256：962cd4c9b9ef95b9048ccd585e1d50c7d4d0c8eb9fe873651106b169180617da。源码JAR SHA-256：16bc41321963ca47d39445b3fe7149c42a3b628f570837a7d4a1e9371c50099c。构建使用OpenJDK21.0.10、Maven堆192 MiB、测试堆160 MiB；命令与报告见单元证据。产物、Surefire、覆盖率及索引副本保存在runtime/releases/1.10.0。[验收索引](evidence/acceptance.json)绑定全部运行器、服务端/客户端日志及失败记录。

## 三国实服结果

三名普通客户端分别建立相邻城市；真实存入物资、登记道路及声明途经过境国的通道。声明后不能交易；只有过境国当前创始人可预览并批准精确区块许可。旧报价遇到许可版本变化被拒绝，不扣钱、不占库存。

7个铁锭每件2.50，货款17.50、3%出口税0.52、通行费0.70，总计18.72。一次公开多方结算后，买方981.28、卖方18.02、第三国0.70。撤销许可后货物暂停；重放旧批准仍保留撤销版本。第三国余额不足时全额退款等待，买卖国余额与商品均不先行改变。恢复原0.70后同一退款回执完整逆转18.72，七件原物一次退回；重启重放无重复。

第二笔按相同价格付款后，真实Core战争、过境区块国家claim移除和道路缺口依次阻断运输。另一个收费路线不能借用原款项；双方确认免费替代路线后恢复，第三次启动继续交付。最终买方981.28、卖方18.02、过境国0.70，商品只从卖方到买方转移七个；过境国木板始终保持建站后原量。统计只含一笔、七件、17.50货款、2.50均价。已交付货物拒绝退款，未售余量关闭后守恒退回。

运行目录：runtime/transit110-r2/transit-acceptance/2026-11-25T13-49-31-934Z。三套金融实服均使用Core候选bc720cda，JAR SHA-256为bb7b8a2c66334964389eeda15c8cbe38c97a370acc9f6bec264dc19e1e95dd9c。该候选7,020项构建测试无失败/错误，21项环境相关跳过，不代表MySQL/Redis联机通过；可审阅补丁与出处见[上游说明](../upstream/starcore/README.md)。

## 回归、迁移和限制

既有关税15阶段完整重跑，覆盖税率变化、报价到期、库存竞争、含税全额逆转和货款统计。零税退款13阶段验证旧单收款方契约、余额不足冻结、恢复重试和重启。迁移从已经通过验收的真实1.4停止存档复制，保持源哈希不变；旧库存、付款、物流、交货统计及玩家背包不变。市场升为schema5，旧购买过境条款为空；四个过境表只初始化新命名空间和空记录，两次启动不补扣旧款。

首次过境尝试在夹具读取许可时遇到IllegalAccessException，完整保留于runtime/transit110；修复为公开接口调用后重新构建帮助文本并在全新目录通过，未覆盖失败记录。退款首次停服时记录一条“StarWorld scheduler is stopping”，发生在禁用阶段；持久退款次启恢复且无货币/物品重复。Paper空超平坦生成提示和缺少可选ProtocolLib的替代菜单提示保留，未出现运行期StarWorld异常。

物资、国库余额及道路种子均为明确测试干预，不冒充生产收入。当前仍只支持Paper主线程，不包括CE视觉/音频、Folia、长期在线容量或完整发行组合。此前1.9构建提交d57b289的[CI #59](https://github.com/addxiaoyi/StarWorld/actions/runs/45618803330)成功，见[历史CI索引](evidence/ci/1.9.0-20261125.json)；它不替代本版CI。

历史结果见[1.9关税](history/test-results-1.9.0.md)、[1.8退款](history/test-results-1.8.0.md)及[1.4完整发行](history/test-results-1.4.0.md)。完整打包从1.10起要求本版三国套件、三次启停/九份客户端日志、精确候选JAR和完整两层Core补丁链。

# 更新日志

## 1.0.3（生物搬运名称与提示本地化）

`@Mod.version`、`mcmod.info` 与 `build.sh` 默认版本号已由 1.0.2 改为 **1.0.3**，前置 BackportAPI 1.1.0 不变。
正式产物：`CarryOn-Unofficial/build/carryon-1.0.3.jar` 与 `CarryOn-Unoffcial-1.0.3.jar`。

## 1.0.2-lang（生物搬运名称与提示本地化，已并入 1.0.3）

**反馈**：抱起生物时，快捷栏/物品栏显示的生物名称是英文原名（`Sheep` 等），相关命令提示为硬编码英文。

**根因**：`ItemEntity.getItemStackDisplayName` 把 `EntityList` 原始注册名（如 `"Sheep"`）直接传给
`StatCollector.translateToLocal`，而原版/模组生物的翻译键是 `entity.Sheep.name`（或马属细分键、驯服豹猫的
`entity.Cat.name`），查不到键时 `StatCollector` 原样回显英文注册名；`CustomName` 名牌名也未被读取。
`CommandCarryOn` 的 `clear` / `debug` 提示同样硬编码英文，`debug` 的 `Entity Name` 打印原始注册名。

**改动**（仅 `CarryOn-Unofficial/` 本体，前置 BackportAPI 1.1.0 与版本号 1.0.2 不变，兼容已有 1.0.2 搬运 NBT）：

| 文件 | 内容 |
|---|---|
| `common/item/ItemEntity` | `getItemStackDisplayName` 改调 `getEntityDisplayName`（纯 NBT 读取，不实例化实体）：名牌 `CustomName` 优先且原样保留 → 细分键（`EntityHorse` 按 `Type` 取 `entity.horse/donkey/mule/zombiehorse/skeletonhorse.name`；驯服 `Ozelot` 取 `entity.Cat.name`）→ 通用 `entity.<注册名>.name`；当前语言缺失时经客户端 `StatCollector`（`en_US` 合并表）与 `translateToFallback`（vanilla `en_US` 表）回退英文；所有语言都无键时退回实体类型名，不显示 `entity.xxx.name` 裸键。`getEntityName` 仍返回原始注册名供放置/重建实体使用，功能不变 |
| `common/command/CommandCarryOn` | `clear` 成功提示、`debug` 未搬运提示、玩家专属报错改为 `ChatComponentTranslation`（仅用 1.7.10 支持的 `%s` 占位符），英文文案与原输出逐字一致；`debug` 的 `Entity Name` 改用本地化显示名（日志仍记原始注册名） |
| `assets/carryonunoffical/lang/en_US.lang`、`zh_CN.lang` | 补齐上述提示键的英文与简体中文翻译；其他未提供的语言自动回退到 `en_US.lang` |

**验证**：`build.sh 1.0.2-lang`（47 源文件、class major 52）通过；重混淆字节码核对新增 MC 引用仅
`StatCollector.func_150826_b` 与 `ChatComponentTranslation.<init>`；`tests/run_tests.sh` 全过（含跨模组抽样 `failures=0`）；
真实类加载冒烟 19 项断言全过（zh_CN 翻译、CustomName 优先、驴缺 zh_CN 时回退 `Donkey`、仅英文键的模组生物回退英文、fr_FR 回退英文提示）。
产物：`build/carryon-1.0.2-lang.jar` 与 `build/CarryOn-Unoffcial-1.0.2-lang.jar`（未自动替换游戏 mods 目录中的 jar）。

## 1.0.2-entitydupe（生物叠放复制修复，未正式发版）

**反馈**：抱起羊 A 后放到羊 B 身上，羊 B 上方出现两只叠放的羊，总数为 3。

**根因**：Backhand 1.9.0 覆写了 `Minecraft.rightClickMouse`，右键实体时按主手/副手各调用一次
`func_78768_b`（`interactWithEntitySendPacket` → 发 `C02PacketUseEntity(INTERACT)` 并返回客户端
`interactWith` 的结果）。客户端 `interactWith` 对羊与 CarryOn 物品都返回 false（CarryOn 事件处理器
只在 `EntityPlayerMP` 上工作），于是**一次右键先后发出两个 `C02(INTERACT)`**；两次之间
`BackhandUtils.useOffhandItem` 把客户端 `currentItem` 切到 Backhand 追加的副手槽（36）并同步
`C09PacketHeldItemChange`。

CarryOn 原逻辑用 `Hands.getMainhand()`（即 `player.getHeldItem()` → Backhand 的
`InventoryPlayer.getCurrentItem()`）：`currentItem == 副手槽` 时它返回的是**副手物品**，
`Hands.setMainhand()` 也会按 `currentItem` 写进副手槽。

1. **拾取点击**：第 1 个 C02 在潜行且双手为空时拾取羊 A，把搬运堆 `S` 放进主手槽 k 并 `setDead`；
   第 2 个 C02 时服务端 `currentItem=36`，`main` 读到副手（空）、`off` 空、玩家仍在潜行，
   且 `canPlayerPickUpEntity` 不检查 `isDead` → 对已死亡的羊 A 再次 `storeEntityData`，生成第二份
   同 UUID 的搬运堆 `S2`，又被 `setMainhand()` 写进**副手槽**。一次拾取得到两份相同 NBT 的搬运堆。
2. **叠放点击**：第 1 个 C02 用主手 `S` 调 `stackEntityOn`，生成羊副本 ① 并挂到羊 B 上；随后 C09(36)，
   第 2 个 C02 的 `main` 读到副手槽的 `S2`，叠放分支不检查副手、`stackEntityOn` 也没有同 UUID
   存活实体去重（`placeFromItem` 的 `removeStaleCopy` 只有地面放置路径有）→ 再次反序列化同一份 NBT
   生成羊副本 ②，此时 `getTopPassenger()` 已变成副本 ①，副本 ② 便骑到副本 ① 上。
   结果：羊 B + 两只同 UUID 的羊 A 副本叠放 = 3。

**证据**：运行实例存档 `r.-1.-1.mca` 中 `(-338.5, 64/64.975/65.95, -58.5)` 为三级 `Riding` 链
（顶层与中层 Sheep 除 Pos.y 外所有字段逐项相同、同 UUID `f0b978d1…`，底层为羊 B `fc526725…`）；
运行中 JVM 堆转储里服务端世界该处为 `eid 41425` / `eid 41426`（连续 ID、`ticksExisted` 同为 36、
UUID 相同）`41426 → 41425 → 40210(羊 B)`，客户端世界同 eid 链；服务端玩家 `currentItem=4`、
`backhand$mainhandSlot=4`、副手槽 36 与主手槽 4 均已在复制后被消费为空。

**改动**（均在 `CarryOn-Unofficial/`，前置与版本号不变）：

| 文件 | 内容 |
|---|---|
| `common/handler/CarryHands`（新） | 始终解析真正的主手快捷栏槽位 0..8：Backhand 下按 `getOffhandSlot`/`backhand$mainhandSlot` 反射区分，并把被 `HotbarLockServer` 等直接改 `currentItem` 后变旧的槽位同步回 Backhand；读写按槽位进行，不再经过带副手重定向的 `getCurrentItem()` |
| `common/event/ItemEntityEvents` | `onEntityRightClick` 拒绝空/已死目标；拾取分支增加 `CarryLock.isCarrying` 防重入并把堆写入真实主手槽；`stackEntityOn` 改为事务式：快照 NBT → 先 `clearEntityData` + 清主手 → 生成/挂载，生成或挂载失败按快照回滚；新增存活同 UUID 实体检查，命中时消费过期堆并记 `[CarryOn] stack skipped` 日志 |
| `common/handler/PickupHandler` | `canPlayerPickUpEntity` 拒绝 null / `isDead` 目标 |
| `client/event/RenderEvents`、`RenderEntityEvents`、`common/event/ItemEvents`、`CommandCarryOn`、`ItemEntity`、`ItemTile` | 主手读写统一切到 `CarryHands`；方块拾取包里的 `CarrySlotPacket.slot` 改用解析出的真实主手槽 |

**验证**：`build.sh 1.0.2-entitydupe` 编译 + 重混淆通过（47 个源文件，class major 52）；
`verify.sh` 与 1.0.2-hotbarlock 基线完全一致（7 条方法、2 条字段，零新增未映射引用）；
`tests/run_tests.sh` 113983 条断言 0 失败。交付 `CarryOn-Unoffcial-1.0.2-entitydupe.jar`，
前置 BackportAPI 1.1.0 未改动；**升级时删/禁用 mods 里的旧 CarryOn jar**。游戏内实测仍待本机完成。

## 1.0.2-hotbarlock（快捷栏锁定热修，未正式发版）

**反馈**：抱起生物后可以切换快捷栏，切走后手上的生物消失、也放不下来。

**根因**：搬运物是普通 `ItemStack`，放在 `inventory.currentItem` 那一格；
`getMainhand()` 就是 `getStackInSlot(currentItem)`。`Minecraft.runTick()` 里
`changeCurrentItem(dwheel)`（滚轮，偏移 536）和
`currentItem = i`（数字键 `keyBindsHotbar[i].isPressed()`，偏移 1339）都没有被拦截，
而原 `InventoryLockEvents` 也只看主手——切走一格后「不在搬运中」自动成立，
背包、渲染、放下、减速、`CarrySlotPacket` 槽位同步全部连锁失效。

**改动**（均在 `CarryOn-Unofficial/`，前置与版本号不变）：

| 文件 | 内容 |
|---|---|
| `common/handler/CarryLock`（新） | 扫 9 格快捷栏 + Backhand 副手判定搬运中，返回应钉住的槽位 |
| `client/event/HotbarLockEvents`（新） | ① `MouseEvent` 取消滚轮；② `KeyInputEvent` 预消费 `keyBindsHotbar` 的 `pressTime`；③ `ClientTickEvent` START/END 把 `currentItem` 钉回搬运格 |
| `common/event/HotbarLockServer`（新） | `PlayerTickEvent`（`side == SERVER`）服务端兜底，防改包客户端 / 网络乱序 |
| `client/event/InventoryLockEvents` | 改用 `CarryLock` 判定（不再只看主手）；客户端入口换 `FMLClientHandler.instance().getClient()` |
| `common/handler/RegistrationHandler` | 新事件按 Forge / FML 两条总线分别注册 |
| `common/config/Configs` | 新增 `lockHotbarWhileCarrying=true`（默认开启，双端需一致） |

**验证**：`build.sh 1.0.2-hotbarlock` 编译 + 重混淆通过（46 个源文件，class major 52）；
`verify.sh` 与 1.0.2 基线完全一致（7 条允许清单、2 条字段、零新增未映射引用）；
新类的原版引用已全部改写为 srg；`tests/run_tests.sh` 113983 条断言 0 失败。
交付 `CarryOn-Unoffcial-1.0.2-hotbarlock.jar`，**升级时删掉 mods 里的旧 jar**。
游戏内实测（滚轮 / 数字键 / 中键 / 放下后解锁）仍需在本机完成。

## 1.0.2（前置 BackportAPI 1.1.0）

**版本发布**：以 1.0.1 为基线，把下面三项通用兼容性修复（fix1 / fix2 / fix3）统一发布为 1.0.2。
源码 `@Mod.version`、`mcmod.info`、`build.sh` 默认版本、`verify.sh` 默认校验目标、
README 与交付 jar 名同步改为 1.0.2；本条只涉及版本号与文档，功能代码、三个默认开关、
前置 `backportapi-1.1.0.jar` 一律未动。

> 与早期回撤的「1.0.2 + BackportAPI 1.2.0」无关：那一版连同它的前置已整体回撤，
> 本版基线仍是 1.0.1 / BackportAPI 1.1.0。

- **fix1 物品形态兜底**：拾取时记录可选 `itemForm`，仅在显示名为未翻译裸键、
  或 `renderBlockAsItem` 零顶点时启用，解决「第一人称不渲染 + 显示 `tile.*` 键」。
- **fix2 3D 模型优先**：`CustomBlockModel` 调 `renderWorldBlock` 复现世界几何（pass 0/1），
  2D 图标降为最后兜底，解决「抱起来显示图标而不是模型」。
- **fix3 通用放置语义**：`PlacementPolicy` + `ItemPlacementSemantics` 用影子物品在快照上跑
  `onItemUse` 推断 meta 后无条件回滚；无 modid、类名、yaw→meta 特判，探针不可复现或失败
  自动退回原路径，解决把朝向写在 `Item.onItemUse` 里的方块放下时不响应朝向。
- 三个开关 `itemFormFallback` / `itemForm3DModel` / `itemPlacementSemantics` 均默认 true，
  可分别退回上一阶段行为。
- 验证：`build.sh 1.0.2` 全链路通过；`verify.sh` 与上一基线同为 7 条允许清单、零新增未映射引用；
  `tests/run_tests.sh` 113983 条断言 0 失败；class major 52（Java 8）。
- 部署：mods 目录只保留一个生效的 CarryOn jar（`CarryOn-Unoffcial-1.0.2.jar`），
  原生效的 1.0.1 构建改为 `.jar.disabled`；BackportAPI 1.1.0 保持不动。游戏内实测仍在本机完成。

## 1.0.2-fix3（通用的放置朝向语义推断）

**反馈**：放下 cfm 容器方块时不会「正面面向自己」；诊断确认四条可改写朝向的路径
（合成 IBlockState 属性、setBlockState、onBlockPlacedBy、PostPlaceRotators）全部落空，
因为 cfm 把朝向编码在独立 `ItemFurniturePlacer.onItemUse` 算出的 meta 0..3 里。
移植分析 §4.1 早在移植前就写明：1.7.10 无属性系统，只能退化成方块白名单，
「其余方块按原 meta 放置」——这是当时接受的功能降级，不是回归。

- 新增 `common/handler/PlacementPolicy`：无 MC 依赖的纯决策层（面顺序、meta 合法域、
  行为准入、采纳判据、候选去重、点击坐标反推），可独立编译穷举测试。
- 新增 `common/handler/ItemPlacementSemantics`：通用「放置语义探针」。候选物品来自
  NBT 物品形态 / `getItemDropped` / `getItemFromBlock` 三路公开 API；按 `onItemUse`
  方法签名（重载混淆后名字会变、签名不变）判定是否携带自定义放置语义；用影子
  ItemStack 在目标格及六邻居的完整快照上跑一次 `onItemUse`，只读它写出的 meta，
  随后无条件回滚。世界最终状态仍由原有 placeFromItem 流程产生。
- 不出现任何 modid、类名清单、yaw→meta 数值表或单面特判：六个面按「真实点击面优先」
  确定性遍历；标准 ItemBlock、固定 meta 型物品、探针抛异常、放错方块、非法 meta、
  推断值等于原值都自动退回原路径。属性路径已有结果时不覆盖。
- 新增开关 `itemPlacementSemantics`（默认 true）；设为 false 回到 fix2 行为。
- 成功时在日志打一行 `[CarryOn] placement semantics <block> meta=<old>-><new> side=... item=...`。
- 可复现性复核：同一探针重复采样，meta 不一致（随机变体型物品，如 cfm 的
  `itemStonePath` 用 `rand.nextInt()` 挑 meta）即放弃采纳，仍是不认识 mod 的行为判据。
- 验证：`tests/run_tests.sh` 共 113983 条断言全通过（面顺序、全 meta 域、准入 / 采纳
  真值表、候选去重、可复现性、六面坐标往返、20000 轮随机压力）；对 4 个不同 mod 的
  真实字节码抽样分类稳定；`verify.sh` 与 fix2 基线同为 7 条，零新增未映射引用。

## 1.0.2-fix2（3D 模型优先，2D 图标仅作兜底）

**反馈**：fix1 搬起 cfm 洗衣机时第一人称显示的是放大的 2D 图标，不是 3D 模型。

- 原因不是渲染失败：fix1 为规避风险，主动跳过 `renderWorldBlock` 改画物品图标。
  cfm 3.4.7 没有注册任何 `IItemRenderer`，47 个 ISBRH 的几何全部只在
  `renderWorldBlock` 里，`renderInventoryBlock` 为空。要模型就必须走世界渲染器。
- 新增 `client/render/CustomBlockModel`：伪造单格 `IBlockAccess`，调用
  `RenderingRegistry.renderWorldBlock`，自行开闭 Tessellator 批次，
  pass 0/1 各一遍（cfm 的玻璃门只在 pass 1 追加），`glTranslate(-0.5)` 把 0..1
  几何居中；完整保存/还原 `RenderBlocks` 单例状态与 `ClientProxy.renderPass`。
  反编译确认 cfm 的世界渲染器不读 TileEntity，故洗衣机/洗碗机等容器方块同样适用。
- 渲染回退改为三级：model override → 3D 世界几何 → 2D 图标。任一级抛异常自动降级，
  不会回到「手里什么都没有」。每个方块只在日志报一次
  `[CarryOn] world model OK/MISS: <name> renderType=... passes=... vertexData=...`。
- 新增开关 `itemForm3DModel`（默认 true）；设为 false 可退回 fix1 的纯图标行为。
- 环境核对：JDK 25 + lwjgl3ify + Angelica 2.2.44（对 `Tessellator` 有 5 个 Mixin），
  12 GB 堆占用 5.1 GB、无 OOM / GL 错误 / CarryOn 异常；fix1 的 `SpriteFallback`
  已证明 `startDrawingQuads/draw` 在该环境可用。假世界为静态单例，每帧无额外分配。

## 1.0.2-fix1（基于 GitHub 旧版本 286cc535，前置仍为 BackportAPI 1.1.0）

**通用兼容性修复**：搬运「方块 / 物品解耦注册」的模组方块时，第一人称不再隐形、显示名不再是一串未翻译的键。
典型触发者是 MrCrayfish's Furniture 3.4.7（洗衣机、洗碗机等全部 ISBRH 家具），但不针对任何 modid 特判。

- 这类模组只在 `renderWorldBlock` 里提供世界几何，`renderInventoryBlock` 为空且
  `shouldRender3DInInventory()` 返回 false，名字与 2D 图标都挂在一个独立的 `Item` 上；
  CarryOn 原先只从 `Block` 出发，于是 `renderBlockAsItem` 零顶点、
  `Item.getItemFromBlock` 又只拿到 FML 自动生成的默认 ItemBlock（缺 `tile.*` 翻译键）。
- 拾取时额外记录一个**可选**的 `itemForm`（`getItemDropped` 得到的物品注册名）。
  只在原路径失败时启用两条兜底：名字仍是 `tile.*` / `item.*` 裸键时改用物品形态的名字；
  `renderType >= 42` 且 Forge 的 `renderItemAsFull3DBlock` 为 false 时改画物品形态的 2D 图标。
- 不调用 `renderWorldBlock`、不伪造 `IBlockAccess`、不改写 `RenderBlocks` 单例状态、
  不碰 `canRenderInPass`；原版方块与正常模组的路径逐字不变，老物品自动回退到原行为。
  配置 `itemFormFallback`（默认 true）可一键关闭全部新行为。
- 只改 CarryOn 本体，BackportAPI 1.1.0 无需更换。

## 1.0.1（前置 BackportAPI 1.1.0）

**现在 Java 8 也能玩了，不再需要 Java 17 + lwjgl3ify。**

以前只能在 lwjgl3ify 的高版本 Java 环境里启动，不是模组真的需要新 Java，而是 Forge 1.7.10 带的是一份很老的 SHA-1 签名：Java 8 还会去核对它，前置库 BackportAPI 往同一个包里加的几个类因此被判"签名不一致"、直接被系统拒绝加载，游戏在启动阶段就报错退出；Java 17 及以上默认不再承认这种老签名，问题只是被掩盖了。这次把这几个类挪到了 BackportAPI 自己的包名下，不再和 Forge 的签名包混在一起，Java 8 / 17 / 21 / 25 都能正常启动，lwjgl3ify 装不装都行。

另外搬东西的方式改回原版习惯：**蹲下 + 右键**搬起，**松开蹲下键**再右键放下。

**抱起东西时第一人称不再出现手臂。**

之前抱大箱子看不见手，是因为手被箱子的模型挡住了；换成水晶箱、节点稳定器这类体积小的方块，右下角就会露出原版那只右手。这只手是原版 `ItemRenderer.renderItemInFirstPerson` 无条件画的（和手持物是两段独立绘制，隐藏手持物的那层拦不住它）。现在搬运时取消第一人称手部渲染，整只手臂（以及本来就被隐藏的手持物）都不再绘制；深度清理和 70° 投影改由模组自己补上。

同时也删掉了早先额外补画的那只手臂，第一人称只剩搬运物本体。空手、手持普通物品时手臂与以前完全一样。

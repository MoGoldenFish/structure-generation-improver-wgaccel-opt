# Structure Generation Improver (WGAccel & FTF Optimized Fork)

针对 **Minecraft 1.21.1 (NeoForge)** 下 **Structure Generation Improver (SGI) 2.1.3** 的深度性能优化与多模组兼容分支。

本分支专注于解决 **SGI** 与 **WGAccel (GPU 世界生成加速)**、**FreeTerraForged (FTF)**、**C2ME (多线程区块系统)** 以及 **FTF Roads (`rwheight`)** 共存时的 GPU 管线熔断、高度采样延迟、线程锁竞争以及主线程死锁冻结问题。

---

## 目录

- [一、WGAccel (`wgaccel`) 兼容性与 GPU 熔断修复](#一wgaccel-wgaccel-兼容性与-gpu-熔断修复)
- [二、FreeTerraForged (`freeterraforged`) 高度直读加速](#二freeterraforged-freeterraforged-高度直读加速)
- [三、FTF Roads (`ftfroads` / `rwheight`) 崩溃与主线程死锁修复](#三ftf-roads-ftfroads--rwheight-崩溃与主线程死锁修复)
- [四、Structure Generation Improver (`structure_generation_improver`) 自身性能优化](#四structure-generation-improver-structure_generation_improver-自身性能优化)
- [五、验证与基准数据](#五验证与基准数据)
- [六、构建与安装](#六构建与安装)

---

## 一、WGAccel (`wgaccel`) 兼容性与 GPU 熔断修复

实现位置：`com.vivideru.sgi.mixin.compat.Wga*`（由 `SgiMixinPlugin` 检测 `wgaccel` 存在时按需加载，`@Pseudo` 无硬依赖）

| 目标类 | 目标方法 | 问题所在 | 修复方案 |
| :--- | :--- | :--- | :--- |
| `com.wgaccel.gen.ModTerrain` | `shapes(BeardifierOrMarker)` | SGI 用 `TerrainShaper.Function` 包装了原版 `Beardifier`，而 WGAccel 只识别原版 `Beardifier`、No Man's Land 和 RoadWeaver，导致 `ModTerrain.shapes()` 返回 `false`。WGAccel 因此将 SGI 塑形区块放到 GPU 上按未塑形地形计算，在 1/64 实时校验时发现 GPU 与 CPU 方块不一致，触发 `GpuNoiseFill.failed = true`，**永久关闭整个世界的 GPU 噪声填充**。 | `WgaModTerrainMixin`：当 `beardifier instanceof TerrainShaper.ShapedSurface` 时返回 `true`，将仅受 SGI 塑形影响的那一小部分区块分流回 CPU，其余 99%+ 区块继续保持在 GPU 运行且不再触发全局熔断。 |
| `com.wgaccel.gen.ModTerrain` | `top(BeardifierOrMarker)` | WGAccel 的 `FillToGround.trim()` 依赖 `ModTerrain.top()` 获取结构地形的最高 Y 边界；SGI 塑形抬高地形后未上报最高点，导致空气裁剪过低削平地基，或校验失败关闭 `FillToGround`。 | `WgaModTerrainMixin`：返回 `TerrainShaper.ShapedSurface.maxShapedY()`，为 `FillToGround` 提供准确的安全高度上限。 |
| `com.wgaccel.gen.GpuNoiseFill` | `structureTerrain(ChunkAccess)` | Look-Ahead 后台线程在 `STRUCTURE_REFERENCES` 阶段仅通过原版 `terrainAdaptation != NONE` 判断是否需要规避预计算，遗漏了原版为 `NONE` 但仍会被 SGI 塑形的结构，导致 GPU 白算大量最终会被丢弃的 Stand-in 区块。 | `WgaGpuNoiseFillMixin`：结合 `TerrainConformUtil.chunkMayBeShaped(chunk)`，提前识别将被 SGI 塑形的区块，消除无效 Look-Ahead GPU 算力浪费。 |
| `com.wgaccel.gen.GpuSurface` | `begin(...)` | SGI 的 `SurfaceRulesContextMixin` 会对切削地形减去 `surfaceDrop(x, z)` 以保留草/泥/沙等表层覆盖，而 `GpuSurface` 在 GPU 上未计入该偏移；1/64 校验检测到表层差异后触发 `GpuSurface.failed = true`，**永久关闭整个世界的 GPU 地表生成**。 | `WgaGpuSurfaceMixin`：仅对 `NoiseChunk` 含有 `TerrainShaper.ShapedSurface` 的区块取消 `GpuSurface.begin()`，使其走带 `surfaceDrop` 的 CPU 地表规则，非 SGI 区块全部留在 GPU。 |
| `com.wgaccel.gen.SurfaceAhead` | `filled(...)` | 对即将被 SGI 塑形且已分流至 CPU 地表的区块，提前派发 GPU 地表预计算会造成算力与显存浪费。 | `WgaSurfaceAheadMixin`：检测到 `TerrainShaper.ShapedSurface` 时跳过 `SurfaceAhead.filled()`。 |

---

## 二、FreeTerraForged (`freeterraforged`) 高度直读加速

实现位置：`com.vivideru.sgi.worldgen.FtfHeightBridge` & `NaturalHeights.probe(...)`

| 目标类 | 目标方法 / 字段 | 问题所在 | 修复方案 |
| :--- | :--- | :--- | :--- |
| `etcodehome.freeterraforged.world.worldgen.FTFRandomState`<br>`etcodehome.freeterraforged.world.worldgen.GeneratorContext`<br>`etcodehome.freeterraforged.world.worldgen.cell.heightmap.FilteredChunkCache`<br>`etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler` | `isTerraForged()`<br>`generatorContext()`<br>`filteredChunkCache.getExistingFilteredCell(int, int)`<br>`CellSampler.getCachedOrLookup(WorldLookup, int, int, boolean)` | `TerraForgedChunkGenerator` 继承自 `NoiseBasedChunkGenerator`，原版 SGI 的 `NaturalHeights.probe()` 对所有 `NoiseBasedChunkGenerator` 均调用 `iterateNoiseColumn()` 从世界最高点向下逐格步进 3D 密度场；在 FTF 384~2000 格超高世界中单列采样开销极大，每个结构需采样上百列，严重拖慢规划与塑形阶段。 | 通过 `MethodHandles` (`invokeExact`) 建立零硬依赖反射桥：<br>1. 优先命中 `FilteredChunkCache.getExistingFilteredCell(x, z)`（正确适配 FTF 1.0.0094 的 `Cell[580]` 填充布局并复用 FTF 线程局部 `ChunkMru`）；<br>2. 未命中时调用 `CellSampler.getCachedOrLookup(lookup, x, z, false)`，跳过气候噪声并复用 FTF `Cache2d`；<br>3. 按 `TerraForgedChunkGenerator.resolveBaseHeight` 规则结合 `cell.riverWaterLevel` 精确换算 `ground` 与 `top`（支持高海拔河流/湖泊/湿地水面）。 |

---

## 三、FTF Roads (`ftfroads` / `rwheight`) 崩溃与主线程死锁修复

实现位置：`com.vivideru.sgi.mixin.compat.FtfRoads*`（由 `SgiMixinPlugin` 检测 `ftfroads` 存在时按需加载，`@Pseudo` 无硬依赖）

> **故障链路**：`JigsawFast` 遇到空 `VoxelShape` 抛出异常 → C2ME 将该区块标为 `MARK_BROKEN`（Future 永不完成）→ 随后 `Regen.inPlace` / `RoadBanks.strip` 在 `Server thread` 上通过 `hasChunk()` 误判非 `FULL` / 坏块已加载并调用 `getBlockState()`，最终触发 `ServerChunkCache.managedBlock()` **永久死锁整个服务端主线程**。

| 目标类 | 目标方法 | 问题所在 | 修复方案 |
| :--- | :--- | :--- | :--- |
| `rwheight.JigsawFast` | `blocked(VoxelShape, VoxelShape, StructurePoolElement)`<br>`take(VoxelShape, VoxelShape)` | 在村庄拼图加速碰撞检测中未判空直接调用 `voxelShape.bounds()`，当 `free` 或 `piece` 为空 `VoxelShape` 时抛出 `UnsupportedOperationException: No bounds for empty shape.`；即使外层 `VillageBuild` 捕获后回退重放，仍处于 `JigsawFast.RUN` 上下文中导致二次崩溃逃逸至 C2ME，触发区块 `MARK_BROKEN`。 | `FtfRoadsJigsawFastMixin`：在 `blocked()` 中对空 `VoxelShape` 返回与原版 `Shapes.joinIsNotEmpty(..., ONLY_SECOND)` 等价的布尔结果（`piece` 为空返回 `false`，`free` 为空返回 `true`）；在 `take()` 中跳过空形状记录，使原本崩溃的村庄恢复正常生成。 |
| `rwheight.Regen` | `inPlace(ServerLevel, long)` | 就地铺路前仅用 `serverLevel.hasChunk(x, z)` 检查 3×3 邻块是否就绪。在 C2ME 下处于中间阶段（如 `STRUCTURE_STARTS`）或 `MARK_BROKEN` 的区块也会使 `hasChunk()` 返回 `true`，导致随后在 `Server thread` 上调用 `getChunk` / `getBlockState` 触发同步等待并死锁。 | `FtfRoadsRegenMixin`：将 `inPlace` 中的 `ServerLevel.hasChunk` 重定向为 `level.getChunkSource().getChunkNow(x, z) != null`（确保 3×3 邻块已达 `FULL` 状态），未就绪区块按原设计推迟至 `LATER` 队列 100 tick 后重试。 |
| `rwheight.RoadBanks` | `strip(WorldGenLevel, ...)` | 路堤/路堑剥离跨越多个区块边界读取地形方块时同样依赖 `WorldGenLevel.hasChunk()`，在 `ServerLevel` 下会把未达 `FULL` 状态的邻块拉入同步加载而阻塞主线程。 | `FtfRoadsRoadBanksMixin`：在 `ServerLevel` 上校验 `getChunkNow != null`，在 `WorldGenRegion` 上校验中心 ±1 区块范围，未就绪边缘安全退让。 |
| `rwheight.Bridge` | `reshape(WorldGenLevel, BlockPos)` | 桥梁连接端重塑时通过 `WorldGenLevel.hasChunk()` 检查邻块，在 `ServerLevel` 就地生成路径时存在相同的跨区块同步加载阻塞风险。 | `FtfRoadsBridgeMixin`：对 `ServerLevel` 强制校验 `getChunkNow != null`，对 `WorldGenRegion` 校验中心 ±1 区块边界。 |

---

## 四、Structure Generation Improver (`structure_generation_improver`) 自身性能优化

| 目标类 | 目标方法 | 问题所在 | 优化方案 |
| :--- | :--- | :--- | :--- |
| `com.vivideru.sgi.worldgen.NaturalHeights` | `column(...)`<br>`smoothTop(...)`<br>`closedTop(...)`<br>`lowPass(...)` | 1. 使用带装箱 `HashMap<Long, Long>` 并在达上限时全表 `clear()`，造成大量 GC 并在 C2ME 多线程下诱发周期性缓存雪崩；<br>2. 多线程同时查询相同坐标列时各自重复执行探测；<br>3. 热路径每列反复分配临时 `int[]` / `double[]`。 | 1. 重写为 **64 分片 × 4096 组 × 2-way 组相联原生 `long[]` 缓存**（524,288 槽位，伪 LRU 逐槽淘汰，零装箱、永不整表清空）；<br>2. 加入 `IN_FLIGHT` **单飞（Single-Flight）去重**；<br>3. 使用 `ThreadLocal<Scratch>` 复用所有热路径缓冲数组。 |
| `com.vivideru.sgi.worldgen.PieceFloor`<br>`com.vivideru.sgi.worldgen.DecorationFilter`<br>`com.vivideru.sgi.worldgen.SunkStart` | `profile(...)`<br>`isDecoration(...)`<br>`lowered(...)` | 均使用 `Collections.synchronizedMap(new WeakHashMap<>())` 全局粗锁，C2ME 全工作线程在结构判定时互相串行阻塞。 | 全部替换为无锁读取的 `ConcurrentHashMap`（配合弱引用身份键 `IdentityWeakKey` 与按插入计数周期清理）。 |
| `com.vivideru.sgi.worldgen.StructureFilter` | `plan(...)`<br>`fastSkip(...)`<br>`terrainVerdict(...)` | 1. 超过缓存上限后整表 `CACHE.clear()` 造成重新规划雪崩；<br>2. 黑名单与地下结构未在分配 `Key` / `CompletableFuture` 前短路；<br>3. 采样步长未对齐 4 格缓存网格。 | 1. 改为 16,384 上限的渐进式 FIFO 逐条淘汰；<br>2. 新增 `fastSkip()` 在进缓存前 O(1) 跳过纯 ID 黑名单、地下结构、`STRONGHOLDS` 与 `BURY` 结构；<br>3. 采样坐标对齐 4 格网格以直接命中 `TerrainShaper` 高度缓存。 |
| `com.vivideru.sgi.worldgen.TerrainShaper` | `Function.compute(...)`<br>`Function.desiredSurface(...)`<br>`Site.reaches(...)` | 1. 原缓存仅覆盖局部坐标 `0..15`（256 格），`NoiseChunk` 采样区块 `x=16 / z=16` 边界角点时每次都要从头重算；<br>2. `Site` 无总包围盒快速剔除；<br>3. `outerSlopeOnly` 外围融合坡全区块逐格求值开销高。 | 1. 扩展为 **17×17（289 格）缓存网格**，彻底消除边界列重复计算；<br>2. 为 `Site` 增加整体包围盒 O(1) 快速剔除；<br>3. 支持外坡自适应插值（`fastOuterSlope`，仅在存在非 4 对齐逐方块求值时懒触发 9×9 双线性插值，`cellWidth=4` 区块不产生额外采样）。 |
| `com.vivideru.sgi.worldgen.ShapeMath`<br>`com.vivideru.sgi.worldgen.SlopeShape` | `geo(...)`<br>`simplex2D(...)` | 1. `geo()` 对平台盒遍历两遍，且 `t >= 1.0` 时仍计算法线/纹理方向；<br>2. `simplex2D()` 每次调用执行 3 次 `% 12` 整数取模与二维梯度数组寻址。 | 1. `geo()` 合并距离与最近法线向量搜索，并在 `t >= 1.0` 时短路返回；<br>2. `SlopeShape` 预计算 `permMod12` 查表消除取模，扁平化 `GRAD_X` / `GRAD_Y` 并使用无分支 `fastFloor`。 |
| `com.vivideru.sgi.mixin.NoiseBasedChunkGeneratorMixin`<br>`com.vivideru.sgi.worldgen.TerrainConformUtil` | `createNoiseChunk(...)`<br>`doCreateBiomes(...)`<br>`applyCarvers(...)`<br>`expandReferences(...)` | `doCreateBiomes` 阶段在非结构区块上也会触发 `getOrCreateNoiseChunk`，阻塞 WGAccel GPU 生物群系/噪声前置管线；引用扩展阶段对大量黑名单结构无谓遍历。 | 在 `chunk.getAllReferences().isEmpty()` 与全黑名单引用区块上于 `HEAD` 立即返回；`expandReferences` 前置调用 `StructureFilter.fastSkip` 短路。 |
| `com.vivideru.sgi.config.StructureConfigManager` | `generateOrUpdateConfig(...)`<br>`loadConfig(...)` | 需要对 FTF 直读与外坡插值提供可开关配置项同时保持原版配置向后兼容。 | 保留原版全部配置键，新增 `"FreeTerraForged fast height lookup"` 与 `"Fast outer slope interpolation"`（默认均为 `true`）。 |

---

## 五、验证与基准数据

- **实机联机运行日志对比（FreeTerraForged + WGAccel + C2ME + FTF Roads）**：
  - `WGA GPU noise fill`：**全程保持开启（ON），未再因 SGI 发生校验熔断关闭**（对比原版 SGI 在加载数十个区块后即触发 `WGA GPU noise fill off`）
  - `WGA GPU tile noise`：101,376 次校验全部 `IDENTICAL`
  - `fill-to-ground`：2,749 个区块正常裁剪，`0 warnings`
  - `structure refs` 阶段耗时：`55.90 ms/chunk` → **`0.83 ms/chunk`**
  - `carvers` 阶段耗时：`2096.74 ms/chunk` → **`0.78 ms/chunk`**
- **数学精度与吞吐单元测试（3,721 采样点对比原版 2.1.3 字节码）**：
  - `SlopeShape.perlin2D` 最大误差：`0.00e+00`
  - `SlopeShape.simplex2D` 最大误差：`0.00e+00`
  - `ShapeMath.texture` 最大误差：`1.70e-14`
  - `ShapeMath.catmullRomEnveloped` 最大误差：`2.13e-14`
  - `ShapeMath.geo`（含方向法线）最大误差：`1.35e-13`
  - `geo + texture` 1,440 区块纯计算吞吐：`110.97 ms`（约 `0.077 ms/chunk`）

---

## 六、构建与安装

### 环境要求
- Java 21
- Minecraft 1.21.1 / NeoForge 21.1+

### 构建命令
```bash
gradle clean build
```
构建产物位于 `build/libs/structure_generation_improver-2.1.3-wgaccel-opt.jar`。

### 安装方式
将游戏 `mods/` 目录中的原版 `structure_generation_improver-2.1.3-neoforge-1.21.1.jar` 替换为本分支构建的 `structure_generation_improver-2.1.3-neoforge-1.21.1-wgaccel-opt.jar` 即可，无需改动现有 `config/structure_generation_improver.json`。

---

## 开源协议 (License)

本分支的优化修改内容与仓库文档采用 [Creative Commons Attribution 4.0 International (CC BY 4.0)](LICENSE) 协议发布。
原模组 **Structure Generation Improver**（作者 Vivideru）保留其原有权利声明（上游 `neoforge.mods.toml` 中的 `All Rights Reserved`）。


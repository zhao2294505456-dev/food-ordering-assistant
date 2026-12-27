# 成员三 · 地图定位与附近拼单 —— 独立改动交付包

本文件夹只包含成员三负责的「地图定位 + 附近拼单」相关改动，按项目分类归置；其余成员负责的模块、未改动的基线代码均不在本包内。

- 新增文件：10 个
- 修改文件：21 个
- 涉及端：后端、用户端、数据库、配置、脚本、文档

## 一、目录分类

| 分类目录 | 对应主项目模块 | 说明 |
| --- | --- | --- |
| `后端/` | 交接包 `后端/` | Spring Boot 后端：地图接口、距离计算、坐标校验、列表筛选排序分页、增量迁移与单测 |
| `用户端/` | 交接包 `用户端/` | uni-app + Vue3 用户端：地图选点页、定位与距离展示、范围筛选、步行导航入口 |
| `数据库/` | 交接包 `数据库/` | 拼单表坐标列增量 SQL 副本 |
| `配置/` | 交接包 `配置/` | 本地环境变量样例（地图 Key 占位） |
| `脚本/` | 交接包 `scripts/` | 启动脚本注入地图 Key 环境变量 |
| `文档/` | 交接包 `docs/` | 改动说明、文件清单，以及本成员同步过的产品与接口文档 |

> 各分类目录内部保留了主项目的原始相对路径，合并时按原路径放回即可。

## 二、文件放回对照表

### 2.1 后端（15）

| 状态 | 包内路径 | 放回主项目路径 | 作用 |
| --- | --- | --- | --- |
| 新增 | `后端/src/main/java/com/project/platform/config/MapProperties.java` | 同左 | 地图配置属性绑定 |
| 新增 | `后端/src/main/java/com/project/platform/controller/MapController.java` | 同左 | 地图配置 / 地理编码 / 逆地址接口 |
| 新增 | `后端/src/main/java/com/project/platform/service/GeoDistance.java` | 同左 | 坐标校验与 Haversine 直线距离 |
| 新增 | `后端/src/main/java/com/project/platform/config/GroupOrderMapMigrator.java` | 同左 | 启动时幂等补列的迁移器 |
| 新增 | `后端/src/main/resources/db/group-order-map.sql` | 同左 | 旧库手动执行的增量 SQL |
| 新增 | `后端/src/test/java/com/project/platform/service/GeoDistanceTest.java` | 同左 | 距离工具单测 |
| 修改 | `后端/src/main/java/com/project/platform/entity/GroupOrder.java` | 同左 | 新增 pickupLat / pickupLng |
| 修改 | `后端/src/main/java/com/project/platform/dto/GroupOrderRequest.java` | 同左 | Create 新增坐标字段，保留旧构造器 |
| 修改 | `后端/src/main/java/com/project/platform/vo/GroupOrderView.java` | 同左 | Summary 新增坐标与 distanceMeters |
| 修改 | `后端/src/main/java/com/project/platform/mapper/GroupOrderMapper.java` | 同左 | 坐标写入；列表距离计算 / 筛选 / 排序 / 分页 |
| 修改 | `后端/src/main/java/com/project/platform/service/GroupOrderService.java` | 同左 | 列表参数校验透传；发布坐标校验归一 |
| 修改 | `后端/src/main/java/com/project/platform/controller/GroupOrderController.java` | 同左 | 列表接收 lat / lng / radius / page / size |
| 修改 | `后端/src/main/resources/application.yaml` | 同左 | campus.map 配置段 |
| 修改 | `后端/src/main/resources/db/group-order.sql` | 同左 | 建表新增坐标列 |
| 修改 | `后端/src/test/java/com/project/platform/service/GroupOrderServiceTest.java` | 同左 | 坐标校验与落库用例 |

### 2.2 用户端（11）

| 状态 | 包内路径 | 放回主项目路径 | 作用 |
| --- | --- | --- | --- |
| 新增 | `用户端/src/pages/group/pickup-map.vue` | 同左 | 地图选点页（H5 直连高德 JS API，点击地图取坐标） |
| 新增 | `用户端/src/services/map.ts` | 同左 | 地图接口封装 |
| 新增 | `用户端/src/utils/map.ts` | 同左 | 定位 / 距离格式化 / 导航 URI 工具 |
| 修改 | `用户端/src/manifest.json` | 同左 | H5 端 `sdkConfigs.maps.amap` 配置高德 Web端 Key 与安全密钥 |
| 修改 | `用户端/src/pagesMember/address-form.vue` | 同左 | 地址解析改为走后端 `/member/map/geocode`，服务端 Key 不下发前端 |
| 修改 | `用户端/src/types/group-order.ts` | 同左 | 类型新增坐标 / 距离字段 |
| 修改 | `用户端/src/services/group-order.ts` | 同左 | 查询参数与发布坐标，空值剔除 |
| 修改 | `用户端/src/components/GroupOrderList.vue` | 同左 | 定位、距离筛选、卡片距离、地图选点入口 |
| 修改 | `用户端/src/pages/group/detail.vue` | 同左 | 步行导航入口 |
| 修改 | `用户端/src/pages.json` | 同左 | 注册选点页路由 |
| 修改 | `用户端/.env.example` | 同左 | 地图 / HTTPS / 坐标说明 |

### 2.3 数据库 / 配置 / 脚本 / 文档

| 状态 | 包内路径 | 放回主项目路径 | 作用 |
| --- | --- | --- | --- |
| 新增 | `数据库/group-order-map.sql` | 同左 | 增量 SQL 副本 |
| 修改 | `配置/local.example.ps1` | 同左 | 地图 Key 占位 |
| 修改 | `脚本/common.ps1` | `scripts/common.ps1` | 注入地图 Key 环境变量 |
| 修改 | `文档/04_接口与数据入口.md` | `docs/04_接口与数据入口.md` | 接口与表结构说明同步 |
| 修改 | `文档/01_产品使用与当前功能.txt` | `docs/01_产品使用与当前功能.txt` | 补充地图选点、距离展示与步行导航描述 |
| 说明 | `文档/01_成员三改动说明.md` | 不并入代码库（交付说明） | 任务对照、技术决策、接口契约、部署与自检 |
| 说明 | `文档/02_文件清单.md` | 不并入代码库（交付说明） | 逐文件清单与未改动范围 |

## 三、合并到功能分支的步骤

1. 从主项目切出功能分支（如 `feature/group-map-nearby`）。
2. 按上表把文件放回主项目对应路径：新增文件直接加入，修改文件覆盖同名文件。
3. 数据库：新库用 `group-order.sql`（已含坐标列）；旧库执行 `数据库/group-order-map.sql`，或由后端启动迁移器自动补列（幂等，可重复执行）。
4. 配置地图 Key：
   - `CAMPUS_MAP_AMAP_SERVICE_KEY`：服务端地理编码 / 逆地址 Key，只存后端，不下发前端。仓库为课程演示在 `application.yaml` 内置了默认 Key，可直接搜索；公开环境下请替换为自己的 Key 并配置 IP 白名单。
   - H5 地图组件 Key：在 `用户端/src/manifest.json` 的 `h5.sdkConfigs.maps.amap` 填写 Web端 Key 和安全密钥（本包已填当前开发 Key，团队可替换为自己的 Key）。
   - `campus.map.default-lat` / `default-lng`：无定位权限时的默认地图中心，保证仍可手动选点。
5. 本地自检：后端 `mvn test`；用户端 `pnpm build:h5` / `pnpm tsc`；再按 `文档/01_成员三改动说明.md` 第八节走一遍选点发布 → 定位查看 → 附近筛选 → 步行导航。
6. 真机定位：手机浏览器要求 HTTPS 或 localhost；本包不附带本机 HTTPS 证书，部署/演示时请自行配置 HTTPS（本地 CA、反向代理或内网穿透）。

## 四、未改动范围

- 餐品（GroupSelection）、账单（GroupBill/Share/Event）、收款码（GroupCollection）、举报（GroupReport）相关前后端与 SQL。
- 管理端、骑手端目录；鉴权与角色校验；基础商城订单与商品模块。
- 既有测试断言、分摊规则、OCR、对账规则未调整。

## 五、验证状态说明

本包为静态整理交付：源码改动已做过逐文件自查，但生成环境未安装 Maven / pnpm / git，后端编译打包、前端构建与自动化测试均未在生成环境执行，需在负责人本地按第三节步骤验证后再合并。

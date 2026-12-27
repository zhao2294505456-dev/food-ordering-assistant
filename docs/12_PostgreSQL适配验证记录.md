# PostgreSQL / CloudBase 适配验证记录

日期：2026-12-24。本文保留早期标准 PostgreSQL JDBC 适配与验证记录，不代表当前上海部署状态。个人版共享库没有直连端点，后续已完成 HTTP/RPC 事务改造、迁移和回归，并重新生成部署包。

用户要求网站和数据库均在上海，当前使用现有 CloudBase 共享 PostgreSQL HTTP/RPC。实际资源、发布状态、链接及验收以 [上海 HTTP 接入记录](13_上海CloudBase_HTTP接入.md) 为准；不要上传本文历史 JDBC 压缩包。

## 修改范围

| 文件或目录 | 变更 |
| --- | --- |
| `后端/pom.xml` | 增加 PostgreSQL JDBC 与 Spring Security Crypto（只引入密码哈希库，不接管现有登录过滤器） |
| `后端/src/main/resources/application-postgres.yaml` | PG 独立连接、5连接池、时区、结构初始化、PageHelper 方言 |
| `后端/src/main/resources/application-cloudbase.yaml` | 容器内部监听、上传限制、云端日志与环境变量 |
| `后端/src/main/resources/db/postgresql/001-schema.sql` | 独立 PG 基线、57张表（包括上传表和基线记录表）、索引、触发器、初始化锁、非空库保护、CloudBase客户端角色隔离；无测试账号或订单种子 |
| `config/DatabaseConfig.java`、`PostgresIdentifierInterceptor.java`、`GroupOrderMapMigrator.java` | 根据数据库选择原生SQL；PG使用正确标识符引号，原MySQL加坐标迁移只在MySQL运行 |
| `mapper/*`（Java及XML） | 原生ON CONFLICT、生成主键列、附近分页、时间计算、LEFT JOIN后的订单行锁、消息撤回、通知已读；保留MySQL分支 |
| `service/GroupManagementService.java`、`GroupIdempotencyRetention.java`、`controller/IdentityDemoController.java` | PG重复写入与时间语句、JSON字段名、身份材料后台查询适配 |
| `config/PasswordHashes.java`、`controller/LoginController.java`、`AdminController.java`、`service/impl/UserServiceImpl.java`、`AdminServiceImpl.java`、`PhoneAuthService.java`、`entity/Admin.java` | 新密码PBKDF2加盐保存，旧密码登录升级，接口不返回管理员密码，管理员改密使用当前token的身份 |
| `config/CloudbaseBootstrap.java` | 必须固定JWT密钥；首次空管理员表创建账号；不覆盖已有管理员；云端拒绝短信demo模式 |
| `controller/CloudFilesController.java`、`FilesController.java`、`HealthController.java`、`config/WebConfig.java` | 云端头像入库、上传鉴权和图片规范化、原本地文件控制器在cloudbase禁用、健康检查 |
| `管理端/vite.config.js`、`src/views/Login.vue`、`Data.vue`、`Manager.vue`、`Merchant.vue`、`UserData.vue` | `/console/`构建路径、登录跳转、同源上传与原token头 |
| `deploy/cloudbase/*` | 容器镜像定义、Nginx同源代理与SPA回退、进程退出管理、仅允许编译产物的Docker上下文、环境变量占位示例 |
| `scripts/30-build-cloudbase.ps1`、`31-test-postgres.ps1`、`compose.postgres.yaml` | 上传包构建、独立PG回归入口、可选本地PG容器 |
| `后端/src/test/java/com/project/platform/PostgresIntegrationTest.java` | 15项真实PG集成回归，限制为本机`campus_pg_test_`测试库 |
| `service/GroupIdempotencyRetentionTest.java`、`MessageRecallClockTest.java` | 测试夹具用绑定时间替代MySQL专用时间语句，保留过期与权限测试 |
| `README.md`、`docs/04_接口与数据入口.md`、`docs/11_CloudBase_PostgreSQL上线.md` | 上线入口、接口补充、实际部署说明 |

金额算法、Uni-app路由、pages.json、业务token头和已有状态机沿用。工作区原先已有的登录页、登录测试、`smoke-auth.py`等修改保留，本次在现有登录逻辑上增量加入密码兼容。

## 接口与SQL

- 现有拼单、账单、举报、私信、提醒、预计送达接口路径和请求体保持。
- 云端同源 `/api/*` 由Nginx去掉`/api`再交给Java，仍用`token`请求头。
- 云端 `POST /files/upload` 只接受有效用户/管理员的PNG/JPG头像，保存为数据库PNG；`GET /files/download/{uuid}.png` 只返回公开头像。私有业务图片继续走原成员鉴权接口。
- 云端新增 `GET /healthz`，数据库可用返回`{"status":"UP"}`，不返回账号与业务内容。
- PostgreSQL为新库建结构，无需导入MySQL导出文件。`001-schema.sql`作为完整事务执行，重复启动幂等，发现不带基线标记的既有业务表时拒绝继续。
- 没有删除、导出或重导本机MySQL业务数据。只读核查：55张表、32用户、0管理员、15拼单、2账单、0举报；这些记录不进入上传包。

## 已执行验证

1. 在临时目录独立启动 PostgreSQL 17.12，本机15432端口；未安装系统服务，未使用现有MySQL作为测试库。
2. 在独立测试库执行完整`mvn test`：**245项，239项执行通过，0失败，0错误，6项显式MySQL专用回归跳过**。包含15项新增PG集成回归：
   - 哈希密码、账号大小写唯一、旧密码升级、管理员角色和公众注册关闭。
   - 44元账单合计、账单版本、未收齐不能结束、仅发起人最终结束。
   - 附近距离与分页、管理列表JSON字段名。
   - 并发修改同一餐品时仅一个版本成功。
   - 通知去重、已读范围、手机号计数原子写入。
   - 收款码/实付截图私有、预计送达版本、外部链接成员限制。
   - 私信只有双方可读、只能本人限时撤回。
   - 发布信息更新后重新确认、相同幂等请求重放。
   - 管理员登录和举报受理/处理不会代替收款或结束拼单。
   - 头像入库与匿名上传拒绝、重复结构迁移不替换业务记录。
   - 非空未标记数据库拒绝初始化并保留原记录。
   - CloudBase `anon` 数据库角色不能直接读取私有业务表。
3. 两套前端生产构建通过；管理端编译资产使用`/console/`，产物中没有`http://localhost:1000`上传地址。
4. 直接运行**最终上传包内的app.jar**，连接另一个全新PG测试库：首次建表、数据库健康检查、初始管理员登录成功。
5. 针对该Jar实际HTTP端口运行原脚本：`smoke.py` 4组通过、`smoke-assistant.py` 4组通过（BASIC降级）、`smoke-group-notifications.py` 5组通过。包含补款到结束、私有可见性、取消与幂等、并发重复加入去重等。
6. ZIP白名单和Jar内容检查通过：没有本机配置、JWT文件、测试夹具或数据库导出；Linux入口脚本为LF；实际上传包约88.5MB。

测试数据只存在于独立测试库。Maven测试与HTTP回归不向真实外部支付/短信平台发送请求。

## 部署产物

- `.runtime/cloudbase-20261224-225236.zip`
- 同名解压目录可直接选择文件夹上传。
- `.runtime/cloudbase-20261224-225236.sha256` 为压缩包校验值。
- SHA256：`9a5eed0fec56bb58745f1e2f32bf006ed79a2968fdd1ad2fb0f4cd2796d51de1`

## 早期云端核查历史（当前方案以文档13为准）

用户已自行购买个人版并完成 CloudBase CLI 授权。本次只读核查成功连接环境 `campus-pindan-d4gqmg3sl2fc31524`，地域 `ap-shanghai`，状态 `NORMAL`，套餐 `baas_personal`。项目绑定保存在 `.cloudbase/project.json`，不包含登录凭据。

`DescribeEnvInfo` 返回 PostgreSQL `TenantType=SHARED`。`postgres/DescribeDBInstanceAttribute`（2017-03-12）确认 `DBTenantType=tenant`、`DBInstanceStatus=running`、PostgreSQL 17、`DBRestAccessStatus=active`。网络只有内部网关记录和未初始化的空公网记录，没有可用 TCP 端点、VPC 或子网。CloudBase 官方技能说明共享实例仅可 SDK/HTTP 网关接入，不能用作当前 Spring JDBC 数据源；私网配置不能补出缺失的 PostgreSQL 协议端点。

用户已确认保留个人版、另接有免费额度且可直连的 PostgreSQL。已核对 Neon Free 的免费额度、地域和 PostgreSQL 协议/TLS 接入说明，计划使用新加坡、PostgreSQL 17、非池化直连及现有 Hikari 连接池。当前等待连接用户 Neon 账号；还没有创建数据库账号、获取生产密码、运行云库迁移、生成云 API Key、变更权限或升级套餐。

云托管列表当前为空，`tcbr/DescribeEnvBaseInfo`（2022-02-17）返回 `IsExist=false`，须在首次发布前初始化云托管资源；尚未上传/部署。用户已确定服务名为 `cou-campus`，平台分配完整默认域名。本机没有 Docker，**Linux 容器镜像尚未构建，云端尚未验收**。

再次核对现有 ZIP 的 SHA256 与下方记录一致，应用代码及 SQL 未因更换数据库服务商而修改。当前安装的 CLI 3.10.1 实际 `cloudrun deploy --help` 支持 `--env-params`、`--min-num`、`--max-num` 和 `--open-access-types`；以实际帮助为准，不沿用旧技能文档中“无环境变量参数”的限制。环境变量参数会覆盖远端全部变量，发布前必须生成完整集合且不在命令输出或聊天中回显密钥。

接入方案确定后仍需确认：数据库 TLS、网络和 DDL 权限、Docker 镜像构建（基础镜像及 APT 下载）、Nginx 健康检查、默认域名访问提示、Linux 原生 OCR 和实际内存峰值。可选地图、真实短信和模型功能依赖用户自己的服务配置。

没有运行仅适用于短信demo模式的`smoke-auth.py`公网模式测试；云端禁止demo验证码，真实短信需另行配置。保留MySQL开发配置和SQL分支，但这轮没有向原MySQL业务库执行回归写入。

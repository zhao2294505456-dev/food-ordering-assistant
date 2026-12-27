# 上海 CloudBase HTTP 部署记录

更新时间：2026-12-24T17:44:25.493Z。当前状态：**已上线，公网检查通过**。

2026-12-25：短信恢复版005已发布，状态normal、流量100%，线上短信配置已返回enabled=true/mode=aliyun。原阿里云配置已接回，专用短信事务RPC及租约迁移已完成；5项公网核对通过，未主动发送真实短信，真实收码仍需本人确认。详见 [短信恢复记录](14_上海短信功能恢复.md)。

2026-12-25（历史004版）：修复短信关闭时仍停在验证码表单的问题，关闭时自动进入账号密码登录；类型检查、H5构建、6项状态场景及7项公网发布检查通过。此改动是可用性回退，不能替代原有真实短信功能；真实短信在005版接回。详情见 [登录入口修复](10_登录注册轻量化与验证.md)。

## 资源与接入

- 服务名 cou-campus；网站和数据库均使用上海 ap-shanghai。
- 现有 CloudBase 个人版环境 campus-pindan-d4gqmg3sl2fc31524，共享 PostgreSQL postgres-gi7q548e；没有追加购买独享数据库。
- [用户端](https://cou-campus-372311-10-1575039708.sh.run.tcloudbase.com)；[管理端](https://cou-campus-372311-10-1575039708.sh.run.tcloudbase.com/console/)。仅在本记录标明公网检查通过后视为可用链接。
- 云托管容器运行 Java 17、Nginx 和现有两套前端；1核2GB、最小0实例、最大1实例、对外8080。Java仅监听容器回环18080，Nginx同源 /api 转发并去掉前缀。使用非特权端口，避免非root用户绑定1000时权限拒绝。
- 后端经固定 CloudBase HTTPS 网关调用 PostgreSQL RPC，不使用 Neon，不把HTTP地址填入JDBC。原MySQL开发配置和数据未改动。

## 变更文件与接口

- 后端 infrastructure/cloudbase/：服务端HTTP客户端、单语句DataSource、配置、业务原子操作和事务切面。现有 MyBatis/JdbcTemplate 单条读写复用适配器；事务不允许退化为多次自动提交。
- GroupCollectionService.normalize 供相同图片规范化流程复用；IdentityDemoController 保留原成员/管理员入口，HTTP分支用单次RPC提交和审核。审核前核对材料摘要，审核后删除照片和完整号码。
- HealthController 在 ApplicationReadyEvent 之后及数据库探测成功时返回UP；启动脚本等待Java就绪才开放Nginx端口。Docker使用官方 eclipse-temurin:17-jre-noble 和 libtesseract5。初次 jammy 镜像因缺少该包构建失败，已修正后重发。
- deploy/cloudbase/ 的启动、镜像、同源路由和环境变量占位示例；cloudbase/migrations/ 保留正式增量迁移；测试及此部署记录。
- 已有拼单、选餐、账单、收款核对、预计送达、私信、举报、通知、身份材料接口路径和 token 头保持。金额仍使用现有 Java BillCalculator 按整数分计算，数据库复核成员、合计、版本、行锁和发起人最终结束。
- GET /healthz 返回 UP/DOWN，不回显凭据或业务内容。头像入库，私有收款码/实付截图仍走成员鉴权接口。

## 数据库迁移

正式云库已应用并由迁移接口确认 verified=true：

1. 20261224165000_campus_postgres_baseline.sql：57张表的空库基线、非空未标记数据库保护、索引及客户端角色隔离；没有测试种子。
2. 20261224172000_campus_http_rpc.sql：来自后端 db/postgresql/002–006，新增 campus_sql、campus_atomic 及私有业务函数。业务校验、行锁、多表修改及通知在同一PostgreSQL事务内完成；错误会整体回滚。
3. 20261224182321_campus_phone_http.sql：来自007，新增短信租约两列及仅后端可执行的campus_phone_atomic，保留发送额度、错误次数、过期与重放控制，原子核销并注册/绑定。

PUBLIC、anon、authenticated 无业务RPC执行权限，仅 service_role 可执行公开给后端的桥接函数；浏览器不持有服务端Key。新增函数均固定search_path。未知事务或手工setAutoCommit(false)/commit/rollback/batch在HTTP适配器中拒绝执行。

本机MySQL没有导出、清空或重新导入。云库初始化前为0用户、0拼单、0管理员；首次运行只创建独立管理员，不导入本机测试订单。公网检查若创建可用性检查账号，会在检查后禁用，不创建拼单。

## 已执行验证

- 本机独立 PostgreSQL 17，127.0.0.1:15433/campus_pg_test_http；不以正式库运行回归。
- 后端272项，0失败、0错误、6项MySQL专用测试跳过，266项执行通过。包含19项HTTP序列化边界到真实PostgreSQL的业务回归、15项标准PG回归、8项HTTP客户端/数据源单元测试及现有权限/状态测试。3项旧默认MySQL测试最初误用默认配置，随后在独立PG补跑通过；统计取最终报告。
- 覆盖账单合计与版本、并发选餐、发起人结束、重复请求、成员私密范围、失败后整体回滚、通知、消息撤回、身份审核材料私有与清理。强制第二个分摊行失败后，账单/分摊/订单版本全部保持原状。
- 用户端和管理端生产构建通过；最终部署Jar实际连接上海HTTP库，RPC版本1、健康UP、管理员登录成功、匿名受保护请求拒绝。
- 公网HTTP验收详情见本地 .runtime/cloudbase-public-check.result.json；用户端、管理端HTML及静态资产、健康、账号注册登录、成员读取、管理员权限和检查账号禁用通过。003版本状态normal、流量100%。浏览器已打开并返回页面标题“欢迎加入拼单”，但读取页面DOM时自动化工具超时，未完成可视交互复核。

## 运行配置与凭据

启用配置顺序为 postgres,cloudbase,cloudbase-http；后端环境变量包含 CLOUDBASE_ENV_ID、CLOUDBASE_APIKEY、固定 CAMPUS_JWT_SECRET 和首次管理员引导参数。占位示例见 deploy/cloudbase/environment.example.txt。

用户已明确授权创建 cou-campus-runtime 长期服务端Key及当前环境管理权限。Key只保存在被Git忽略的 .runtime/cloudbase-http.env.json 并注入后端，不写入源码、Docker上下文、前端、日志或聊天。轮换/撤销使用控制台对应Key管理。初始管理员凭据也只在该私密文件中，登录后可在管理端修改密码；已有管理员不会被启动过程覆盖。

## 可选外部依赖与限制

- 原阿里云PNVS短信配置与HTTP短信事务已接回，同时保留账号密码注册登录；实际手机收码仍须本人通过网页验收。公网禁止demo验证码。
- 高德地图精确服务和外部AI模型仍需各自有效Key；未配置时保留已有手工地点/基础助手路径，不声称真实外卖、真实支付、外部骑手或收费模型服务已接入。
- 最小实例0可产生冷启动，最大1适合轻量使用；资源消耗仍以控制台套餐额度和实际用量为准，没有追加购买固定出口IP或数据库套餐。
- 原商城/骑手/旧财务参考模块的事务没有迁到HTTP，不作为当前校园拼单公开业务；未知事务失败关闭。站外自定义集成回调未启用。
- 默认域名可用于当前访问；如平台显示默认域名访问提示，以实际页面为准。没有注册或绑定收费自定义域名。
- 之前新建的新加坡Neon空库未使用、未导入、未升级套餐，也未擅自删除。

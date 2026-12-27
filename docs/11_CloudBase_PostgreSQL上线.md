# CloudBase 部署说明

当前方案：网站和数据库均在上海，使用个人版共享PostgreSQL的HTTP/RPC接入。状态：已上线，公网检查通过。

实际资源、当前链接、事务迁移、验证、密钥管理和限制见 [上海部署记录](13_上海CloudBase_HTTP接入.md)。不要使用下文的标准JDBC连接配置部署当前共享库。

以下保留标准PostgreSQL直连方案，供独立TCP数据库场景参考。

## 资源和链接

- 云托管使用当前 CloudBase 环境；数据库必须有与现有 Java 后端兼容的 PostgreSQL 协议端点。私网数据库需核对同地域、VPC 和子网；外部数据库需确认云托管出网、TLS 和服务商访问策略。
- 服务从 **1 核 / 2GB、最大实例数 1** 开始。日常可设最小实例数 0，首次访问存在冷启动；需要连续使用时临时设为 1，用完调回 0。常驻会持续消耗资源点。
- 个人版是资源额度套餐，构建、后端运行、数据库、存储和流量均可能消耗资源点，不是无限运行服务器。以控制台当时展示的额度和超额规则为准。
- 先用平台默认域名即可小范围试用，访客可能需要点击“确定访问”。默认域名并非长期公众服务域名，不承诺无限访问。以后需要直接进入且长期公开使用，再配置自定义域名；境内接入的备案要求按平台控制台执行。

官方参考：[PostgreSQL 服务端连接](https://docs.cloudbase.net/database/postgresql/connecting-to-postgresql)、[Spring Boot 云托管](https://docs.cloudbase.net/run/develop/languages-frameworks/springboot)、[默认域名限制](https://docs.cloudbase.net/service/alias)、[自定义域名](https://docs.cloudbase.net/run/deploy/networking/custom-domains)、[计费说明](https://cloud.tencent.com/document/product/876/127357)。核查日期：2026-12-24。

## 已准备的上传包

项目 `.runtime/cloudbase-日期时间.zip` 为可上传的部署包，解压后根目录有：

```text
Dockerfile
.dockerignore
app.jar
nginx.conf
entrypoint.sh
user/          用户端 H5 构建产物
console/       管理端构建产物
```

包里没有本机数据库导出、已有用户或测试拼单，也没有 `配置/local.ps1`、`.env.local`、JWT 文件、二维码、身份证或本机上传目录。不要把整个项目文件夹直接上传，使用这份专用上传包。

以后改代码时重新生成：

```powershell
# 在项目根目录；需要 JDK17、Maven、Node 和 pnpm。
powershell -NoProfile -ExecutionPolicy Bypass -File ./scripts/30-build-cloudbase.ps1
```

这个命令负责构建和打包；回归验证使用下面的独立测试库命令，不会因为打包去连接本机业务库。

## 1. 创建 CloudBase 环境和数据库

1. 登录腾讯云 CloudBase，完成账户所需实名认证。
2. 当前上海共享库方案先按上方 HTTP 接入记录完成业务改造；本节的 JDBC 步骤只适用于另行具备可直连数据库的场景。
3. 为最终选定的数据库确认 **PostgreSQL 协议服务端接入**地址、端口、数据库名及账号。不要使用 HTTP API 地址或实例内部网关 IP 代替数据库连接地址。
4. 此次使用一个全新的业务数据库。保留平台自己的 `auth` / `storage` 等系统结构，不删除系统数据。
5. 使用可以创建本项目表、索引、函数和触发器的服务端数据库账号；这些业务表由 Java 后端读写，前端不直连数据库。连接端点、TLS 校验和网络可达性以当前控制台给出的要求为准。

如果控制台没有提供 PostgreSQL 协议端点，或者个人版当前不能从云托管访问该端点，应先确认账户和环境能力，**不要升级套餐或额外充值来猜测解决**。本地验证不能替代这项云端连通性检查。

## 2. 创建云托管服务

1. 在已购买环境中初始化“云托管”，新建服务 **`cou-campus`**。
2. 选择 **Dockerfile / 容器方式**上传已准备的 ZIP 或解压文件夹，不选择 Node 自动识别部署。Dockerfile 必须位于上传根目录。
3. 容器对外端口填写 **8080**。cloudbase 配置下 Java 的 18080 端口仅供容器内部 Nginx 使用。
4. 配置 1 核 / 2GB、最大 1 个实例，开启公网访问。健康检查使用 **HTTP GET `/healthz`，8080 端口**；首次 Java 启动和数据库初始化时根据构建及运行日志确认就绪，不通过反复增大探针延迟掩盖数据库连接故障。
5. 在“环境变量”填写下一节必填项后部署。

## 3. 环境变量

参考 `deploy/cloudbase/environment.example.txt`。真实密码和密钥只填控制台，或保存在自己电脑被忽略的本地配置中，不写入 Dockerfile、前端和 Git。

| 变量 | 填写方式 |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | `postgres,cloudbase` |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://连接地址:端口/数据库名?currentSchema=public&sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory`，按控制台端点和证书要求填写 |
| `SPRING_DATASOURCE_USERNAME` | PostgreSQL 服务端账号 |
| `SPRING_DATASOURCE_PASSWORD` | 对应数据库密码 |
| `CAMPUS_JWT_SECRET` | 自己生成、固定保存的至少32字节随机字符串；版本更新后保持一致 |
| `CAMPUS_BOOTSTRAP_ADMIN` | 自己选择的3至20位字母、数字、下划线管理员账号 |
| `CAMPUS_BOOTSTRAP_PASSWORD` | 对应12至64位管理员密码 |

JWT 随机字符串可在自己电脑 PowerShell 7 本地生成并复制；不要发到聊天：

```powershell
[Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(48)) | Set-Clipboard
```

首次成功创建管理员后，可从控制台移除 `CAMPUS_BOOTSTRAP_ADMIN` 和 `CAMPUS_BOOTSTRAP_PASSWORD`，重新部署。代码只在管理员表为空时创建，不重置已有账号，也不开放公众管理员注册。

连接池默认最多 5 条连接、空闲连接最少 0。上方示例使用 Java 自带的受信任证书库；若服务商提供专门 CA，需按服务端连接说明将公开 CA 导入 Java 信任库，或改用 `sslfactory=org.postgresql.ssl.LibPQFactory` 并指定 `sslrootcert=/容器内公开CA路径`。TLS 不应通过关闭证书验证来解决。不要把密码拼进 JDBC URL。[pgJDBC TLS 配置](https://jdbc.postgresql.org/documentation/ssl/)

## 4. 打开和分享链接

部署健康后，打开云托管服务的 HTTPS 公网域名：

- `/`：普通用户网站，大家在此自行注册和登录。
- `/console/`：原管理端，使用首次创建的管理员登录。
- `/healthz`：只返回健康状态，不显示数据库账号或业务数据。

平台默认域名可能先显示访问提示，需要访客确认。若通过 HTTP 网关配置入口，触发路径用 `/` 并开启**路径透传**，资源选择这一云托管服务。现有网站自行使用 `token` 登录，网关不要额外要求 CloudBase 用户登录，否则会在注册页前拦住请求。

只想调整默认网址名称时，在首次创建云托管服务时使用已确认的服务名 **`cou-campus`**。默认域名形如 `{服务名}-{随机字符}.{地域}.app.tcloudbase.com`，后缀及随机部分由平台分配；不是拥有一个可任意编辑的独立域名。服务创建后不能改名，最终网址以平台返回值为准。[云托管域名格式](https://docs.cloudbase.net/run/introduction)、[服务名称限制](https://docs.cloudbase.net/run/deploy/service-setting)

API 保留 `/api` 同源访问，由 Nginx 去掉前缀再转发 Java。管理端 history 路由有 `/console/index.html` 回退；用户端和管理端无需配置 localhost，也无需将数据库端口开放给浏览器。

## 数据与更新

- 新环境从空业务数据开始，只自动建立结构。`db/postgresql/001-schema.sql` 包含原基础模块和全部当前拼单模块结构、索引、必要触发器；新增 `campus_uploaded_file` 保存公开头像，`campus_schema_history` 记录基线。
- 迁移有事务和初始化锁，重复启动不会导入测试账号、清空表或重置账单。如果目标已有本项目业务表、却没有 PostgreSQL 基线标记，启动会拒绝覆盖，需先确认数据库目标。
- 本机 MySQL 仍然保留。2026-12-24 只读核查结果：55 张表、32 个用户、0 个管理员、15 条拼单、2 份账单、0 条举报。这些记录没有导出或删除，也不会随 Jar 上传。
- 收款码、实付截图、举报和身份材料仍经原成员/双方/管理员权限读取，不通过公开头像接口返回。私信、站内提醒、发单管理和最终结束规则保持。
- 更新应用时上传新包，连接同一数据库，保留 JWT 密钥。不要新建环境来替代正常应用更新，不删除数据卷或手动重导 MySQL 基础表。
- 新用户密码、管理员密码以带盐 PBKDF2 保存；原本地账号兼容旧密码，并在成功登录后升级。接口不返回密码字段。

## 可选外部服务

账号密码登录和核心拼单无需外部短信/模型密钥。手机号验证码需原真实短信服务配置；公网不允许 `demo` 短信验证码模式。凑凑/盯盯模型问答、私信 AI 回复按原 DeepSeek/豆包配置接入，未配置时依照已有逻辑降级。地图搜索/选点按高德 Web Key 和服务端 Key 配置允许域名；未配置仍可手填取餐点。

Linux 镜像包含本地 Tesseract 库，Jar 包含中英文模型。OCR 在容器上仍需上线实测；图片过大或识别失败可使用原人工编辑入口。付款继续在外部平台完成，本站保留对账记录。

## 本地验证与排障

PostgreSQL 可用 `compose.postgres.yaml` 独立运行，与原 `compose.yaml` 的 MySQL 分开：

```powershell
# 在本机设置自己的开发密码，不在聊天公开。
docker compose -f compose.postgres.yaml up -d
```

该 compose 要求先设置 `CAMPUS_PG_PASSWORD`；数据库仅绑定本机15432端口。新建专用 `campus_pg_test_` 前缀数据库后，按下列变量运行集成回归，测试会写记录，**不得对云端业务库执行**。测试账号需要创建独立测试数据库和测试角色的权限（上述独立容器的`campus_dev`初始化账号具备这些能力）；云端业务账号无需为跑测试而增加这类权限。

```powershell
$env:CAMPUS_POSTGRES_TEST_URL='jdbc:postgresql://127.0.0.1:15432/campus_pg_test_local'
$env:CAMPUS_POSTGRES_TEST_USER='campus_dev'
# CAMPUS_POSTGRES_TEST_PASSWORD 在本机设置。
powershell -NoProfile -ExecutionPolicy Bypass -File ./scripts/31-test-postgres.ps1
```

| 现象 | 处理 |
| --- | --- |
| 页面打开变成下载/提示页 | 默认域名限制；用浏览器确认访问，小范围试用；长期使用配置自定义域名 |
| 502 或健康检查不通过 | 检查8080端口、Java启动日志、PG协议端点和数据库权限；健康检查等待初始化完成 |
| 数据库连不上 | 确认是PG协议地址而非HTTP API，账号、TLS、地域、网络路径符合控制台要求 |
| 注册被网关拒绝 | 使用网站原token登录，关闭额外的CloudBase用户鉴权门槛 |
| 管理端刷新404 | 上传对应新版包，访问 `/console/`，保留路径透传和Nginx回退 |
| 容器重启后用户退出 | 检查CAMPUS_JWT_SECRET是否固定，不用容器临时文件保存云端JWT密钥 |
| 看到本机测试拼单 | 检查是否错误连接了旧库；本包不含测试数据，不能通过清空业务表处理 |

当前验证结果和待确认项见 `docs/12_PostgreSQL适配验证记录.md`。本次没有登录腾讯云账号、创建付费服务或取得实际公网链接；上线后的域名访问、云端PG权限与网络、Linux镜像构建和OCR需在你的CloudBase环境最终验收。

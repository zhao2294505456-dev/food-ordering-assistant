# 复制为 local.ps1 后，仅在自己的电脑填写。请勿提交或发送该文件。
$CampusDbHost = '127.0.0.1'
$CampusDbPort = 3306
$CampusDbName = 'campus_pindan'
$CampusDbUser = 'root'
$CampusDbPassword = 'CHANGE_ME'
# 开发默认1000；调整时还必须修改两端 vite.config 的代理目标。
$CampusBackendPort = 1000
# 可选：凑凑 AI 助手（DeepSeek）。留空时自动降级为 BASIC 基础筛选模式；切勿提交真实密钥。
$DeepSeekApiKey = ''
$DeepSeekModel = 'deepseek-flash'

# 课程演示默认高德 Web服务 Key（公开仓库可见）；正式环境请替换并在高德控制台配置 IP 白名单。
$CampusMapServiceKey = '0c21d0342f64aab2553e155cbe2103fb'
# 前端 H5 地图 Key 已在 用户端/src/manifest.json 配置，这里可空。
# $CampusMapWebKey = ''
# 豆包（火山方舟）模型 ID 或接入点 ID（形如 ep-xxx）；留空用代码默认值。
$CampusDoubaoModel = ''
# 豆包（火山方舟）API key；留空则不启用私信 AI 智能回复。
$CampusDoubaoKey = ''

# 可选：手机号验证码（阿里云号码认证服务 PNVS）。
# auto 只启用真实短信；独立测试库演示需显式设为 demo 和 true。切勿提交真实密钥。
$CampusSmsProvider = 'auto'
$CampusSmsDemoEnabled = 'false'
$CampusSmsAccessKeyId = ''
$CampusSmsAccessKeySecret = ''
$CampusSmsSignName = ''
$CampusSmsLoginTemplate = '100001'
$CampusSmsBindTemplate = '100004'

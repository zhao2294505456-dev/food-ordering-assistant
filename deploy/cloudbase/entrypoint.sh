#!/usr/bin/env bash
set -Eeuo pipefail
if [[ "${SPRING_PROFILES_ACTIVE:-}" == *cloudbase-http* ]]; then
    : "${CLOUDBASE_ENV_ID:?请配置CloudBase环境ID}"
    : "${CLOUDBASE_APIKEY:?请配置仅供后端使用的CloudBase API Key}"
else
    : "${SPRING_DATASOURCE_URL:?请配置PostgreSQL JDBC连接地址}"
    : "${SPRING_DATASOURCE_USERNAME:?请配置数据库账号}"
    : "${SPRING_DATASOURCE_PASSWORD:?请配置数据库密码}"
fi
: "${CAMPUS_JWT_SECRET:?请配置固定的登录签名密钥}"
java -jar /opt/campus/app.jar &
java_pid=$!
nginx_pid=''
shutdown() {
    kill -TERM "$java_pid" 2>/dev/null || true
    if [[ -n "$nginx_pid" ]]; then kill -TERM "$nginx_pid" 2>/dev/null || true; fi
    wait "$java_pid" 2>/dev/null || true
    if [[ -n "$nginx_pid" ]]; then wait "$nginx_pid" 2>/dev/null || true; fi
}
trap shutdown EXIT
trap 'exit 0' TERM INT
# TCP 探针只有在 Java 和数据库已就绪后才能看到 Nginx 端口。
startup_deadline=$((SECONDS + 100))
until curl --silent --fail --max-time 2 --output /dev/null http://127.0.0.1:18080/healthz; do
    if ! kill -0 "$java_pid" 2>/dev/null; then wait "$java_pid" || true; exit 1; fi
    if (( SECONDS >= startup_deadline )); then kill -TERM "$java_pid" 2>/dev/null || true; wait "$java_pid" || true; exit 1; fi
    sleep 1
done
nginx -c /opt/campus/nginx.conf -g 'daemon off;' &
nginx_pid=$!
# 任一进程退出时关闭整个实例，让云托管重启，避免出现只有静态页面能访问的坏实例。
set +e
wait -n "$java_pid" "$nginx_pid"
status=$?
set -e
exit "${status:-1}"

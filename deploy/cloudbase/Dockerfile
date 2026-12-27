FROM eclipse-temurin:17-jre-noble
ENV TZ=Asia/Shanghai \
    SPRING_PROFILES_ACTIVE=postgres,cloudbase \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=55 -XX:+ExitOnOutOfMemoryError -Djava.awt.headless=true -Duser.timezone=Asia/Shanghai" \
    OMP_THREAD_LIMIT=1
RUN apt-get update \
    && apt-get install -y --no-install-recommends nginx libtesseract5 libgomp1 ca-certificates curl tini \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 --create-home campus \
    && mkdir -p /opt/campus /tmp/nginx /opt/site/user /opt/site/console \
    && chown -R campus:campus /opt/campus /tmp/nginx
WORKDIR /opt/campus
# 上传上下文由 scripts/30-build-cloudbase.ps1 生成，只有编译产物和下列部署文件。
COPY app.jar /opt/campus/app.jar
COPY user/ /opt/site/user/
COPY console/ /opt/site/console/
COPY nginx.conf /opt/campus/nginx.conf
COPY entrypoint.sh /opt/campus/entrypoint.sh
RUN bash -n /opt/campus/entrypoint.sh && chmod 755 /opt/campus/entrypoint.sh
USER campus
EXPOSE 8080
ENTRYPOINT ["/usr/bin/tini", "--", "/bin/bash", "/opt/campus/entrypoint.sh"]

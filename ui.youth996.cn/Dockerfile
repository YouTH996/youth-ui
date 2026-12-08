FROM eclipse-temurin:17-jre-jammy
LABEL maintainer="YouTH996<youth996@163.com>"

ENV TZ=Asia/Shanghai \
    LANG=C.UTF-8 \
    LANGUAGE=C.UTF-8 \
    LC_ALL=C.UTF-8 \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -Duser.timezone=Asia/Shanghai"

# 指定路径
WORKDIR /home/youth996

# H2 数据目录，运行时通过数据卷持久化
RUN mkdir -p /home/youth996/data

COPY target/ui-site-1.0.0.jar /home/youth996/ui-site-1.0.0.jar

# 只持久化数据目录，避免整个应用目录被挂载
VOLUME ["/home/youth996/data"]

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
    CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080' || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /home/youth996/ui-site-1.0.0.jar"]

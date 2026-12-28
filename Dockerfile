FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 --no-create-home app
COPY app.jar /app/app.jar
WORKDIR /data
USER 10001
STOPSIGNAL SIGINT
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-Djava.awt.headless=true","--enable-native-access=ALL-UNNAMED","-Duser.home=/data","-Dterminal.jline=false","-Dterminal.ansi=true","-jar","/app/app.jar"]

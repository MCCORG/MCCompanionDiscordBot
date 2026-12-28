FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 --no-create-home app
COPY app.jar /app/app.jar
WORKDIR /data
USER 10001
STOPSIGNAL SIGINT
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-Duser.home=/data","-Dterminal.jline=false","-Dterminal.ansi=true","-jar","/app/app.jar"]

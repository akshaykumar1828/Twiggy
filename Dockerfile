FROM node:24-bookworm-slim AS web
WORKDIR /web
COPY frontend/package*.json ./
RUN npm ci --no-fund --no-audit
COPY frontend/ .
RUN npm run build

FROM python:3.12-slim AS fixtures
WORKDIR /project
COPY scripts/dataset.py scripts/
RUN python scripts/dataset.py

FROM maven:3.9-eclipse-temurin-21 AS app
WORKDIR /project
COPY backend/ backend/
COPY --from=web /web/dist frontend/dist
COPY --from=fixtures /project/backend/src/main/resources/catalogue backend/src/main/resources/catalogue
RUN mvn -B -ntp -f backend/pom.xml package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=app /project/backend/target/twiggy-0.1.0.jar twiggy.jar
ENV COOKIE_SECURE=true
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-Xmx240m","-XX:ActiveProcessorCount=2","-jar","twiggy.jar"]

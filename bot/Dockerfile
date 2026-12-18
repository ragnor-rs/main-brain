# Copies a prebuilt jar. See backend/Dockerfile for why the build happens outside the image.
FROM eclipse-temurin:21-jre

WORKDIR /app

COPY build/libs/bot.jar /app/bot.jar

# The bot holds a Bot API token and nothing else: no database credential, no model key. It
# reaches everything through the backend.
#
# The heap is three quarters of the container's memory limit; see backend/Dockerfile.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/bot.jar"]

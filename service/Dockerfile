FROM eclipse-temurin:17-jre

# Set working directory
WORKDIR /app

# Copy the jar file
COPY build/libs/service-app.jar app.jar

# Expose port
EXPOSE 8080

# Health check (curl not available in jre image, use wget or skip)
# HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
#   CMD curl -f http://localhost:8080/health || exit 1

# Run the application
ENTRYPOINT ["java", "-jar", "app.jar"]

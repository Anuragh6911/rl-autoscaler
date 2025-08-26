FROM amazoncorretto:17

# Set working directory
WORKDIR /app

# Copy the jar file
COPY build/libs/controller-rl-app.jar app.jar

# Run the application
ENTRYPOINT ["java", "-jar", "app.jar"]

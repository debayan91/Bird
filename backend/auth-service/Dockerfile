# Stage 1: Build the application
FROM maven:3.9.6-eclipse-temurin-21 AS build
WORKDIR /app

# Copy the parent pom
COPY pom.xml .

# Copy the auth-service source
COPY auth-service /app/auth-service

# Build the application
RUN mvn clean package -pl auth-service -DskipTests=true

# Stage 2: Create the runtime image
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Create a non-root user
RUN addgroup -S spring && adduser -S spring -G spring
USER spring:spring

# Copy the generated jar from the build stage
COPY --from=build /app/auth-service/target/auth-service-0.0.1-SNAPSHOT.jar app.jar

# Expose port
EXPOSE 8081

# Set the default command to run the application
ENTRYPOINT ["java", "-jar", "app.jar"]

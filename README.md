# grpc-media-upload-service

# Media Upload Simulation (Producer-Consumer)
This project simulates a media upload service using gRPC for communication and Spring Boot for the consumer GUI.

## Prerequisites
* **Java:** JDK 17 or higher
* **Build Tool:** Apache Maven 3.8+
* Spring Boot
* gRPC & Protocol Buffers

## Project Structure

```bash
media-upload-system/
├── media-upload-grpc/  # gRPC server + gRPC and Protocol Buffers definitions
├── producer-service/   # Video producer
├── consumer-service/   # Web interface
└── pom.xml             # Parent Maven project
```

## Running the app
gRPC server
```bash
# Terminal 1
mvn -f media-upload-grpc/pom.xml exec:java
```

Consumer server
```bash
# Terminal 2
mvn -f consumer/pom.xml spring-boot:run
```

Producer server
```bash
# Terminal 3
mvn -f producer/pom.xml exec:java
```

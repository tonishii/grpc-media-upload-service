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
grpc-media-upload-service/
├── media-upload-grpc/   # gRPC service definitions and Protocol Buffers
├── producer/            # CLI app that reads and uploads video files
├── consumer/            # Spring Boot app that receives and stores videos
│   └── src/main/
│       ├── java/        # Application entry point, gRPC server, and storage service
│       └── resources/   # Application configuration and web interface (HTML, CSS, JS)
├── data/
│   └── videos/          # Directory for storing uploaded video files
└── pom.xml              # Parent Maven project
```

## Build
```bash
mvn clean install # if u wanna rebuild else just do

mvn install
```

## Running the app
Consumer server
```bash
# Terminal 1
mvn -f consumer/pom.xml spring-boot:run
```

Producer server
```bash
# Terminal 2
mvn -f producer/pom.xml exec:java
```

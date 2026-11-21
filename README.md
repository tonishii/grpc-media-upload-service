# Media Upload Simulation (Producer-Consumer)
This project simulates a media upload service using gRPC for communication and Spring Boot for the consumer GUI.

## Prerequisites
* **Java:** JDK 19 or higher (compiles with Java 17+)
* **Build Tool:** Apache Maven 3.8+
* **FFmpeg:** Installed and added to system `PATH` (used by the producer to compress `.mp4` videos before uploading)
* Spring Boot
* gRPC & Protocol Buffers

## Project Structure

```bash
grpc-media-upload-service/
├── media-upload-grpc/   # gRPC service definitions and Protocol Buffers
├── producer/            # CLI app that compresses, reads, and uploads video files
│   └── data/            # Input folders per producer thread (folder_1, folder_2, ...)
├── consumer/            # Spring Boot app that receives and stores videos
│   ├── data/
│   │   └── videos/      # Directory for storing uploaded video files
│   └── src/main/
│       ├── java/        # Application entry point, gRPC server, queue, and storage service
│       └── resources/   # Application configuration and web interface (HTML, CSS, JS)
└── pom.xml              # Parent Maven project
```

## Build
```bash
mvn clean install # if u wanna rebuild else just do

mvn install
```

## Running the app
Before running, place your `.mp4` video files inside separate input folders under `producer/data/` (e.g., `producer/data/folder_1`, `producer/data/folder_2`, etc.).

Consumer server (prompts for `c` consumer threads and `q` max queue length; press Enter to use defaults from `application.properties`):
```bash
# Terminal 1
mvn -f consumer/pom.xml spring-boot:run
```

Web GUI (open in your browser once the consumer is running):
```text
http://localhost:3636
```

Producer CLI (prompts for `p` producer threads; press Enter to use default from `config.properties`):
```bash
# Terminal 2
mvn -f producer/pom.xml exec:java
```
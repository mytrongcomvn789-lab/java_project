package com.smartdrone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class SmartDroneApplication {
    /** Điểm khởi động ứng dụng: chạy Spring Boot với toàn bộ cấu hình của backend. */
    public static void main(String[] args) {
        SpringApplication.run(SmartDroneApplication.class, args);
    }
}

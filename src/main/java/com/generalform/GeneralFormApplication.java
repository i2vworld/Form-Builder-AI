package com.generalform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.ZoneId;
import java.util.TimeZone;

@SpringBootApplication
@EnableScheduling
public class GeneralFormApplication {

    static {
        applyTimezone();
    }

    public static void main(String[] args) {
        SpringApplication.run(GeneralFormApplication.class, args);
    }

    public static void applyTimezone() {
        String timezone = System.getProperty("app.timezone", System.getenv().getOrDefault("APP_TIMEZONE", "Asia/Kolkata"));
        ZoneId zoneId = ZoneId.of(timezone);
        System.setProperty("app.timezone", zoneId.getId());
        System.setProperty("user.timezone", zoneId.getId());
        TimeZone.setDefault(TimeZone.getTimeZone(zoneId));
    }
}

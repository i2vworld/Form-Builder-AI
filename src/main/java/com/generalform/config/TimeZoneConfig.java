package com.generalform.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import java.time.ZoneId;
import java.util.TimeZone;

@Configuration
public class TimeZoneConfig {

    public TimeZoneConfig(@Value("${app.timezone:Asia/Kolkata}") String timezone) {
        ZoneId zoneId = ZoneId.of(timezone);
        System.setProperty("app.timezone", zoneId.getId());
        System.setProperty("user.timezone", zoneId.getId());
        TimeZone.setDefault(TimeZone.getTimeZone(zoneId));
    }
}

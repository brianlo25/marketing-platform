package com.example.marketing.reach.interfaces.job;

import com.example.marketing.reach.application.SettingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

/**
 * Start-up work: channel rate limiters from {@code reach_setting}.
 */
@Component
public class StartupInitializer implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(StartupInitializer.class);

    private final SettingService settings;

    public StartupInitializer(SettingService settings) {
        this.settings = settings;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        try {
            settings.initializeRateLimiters();
        } catch (RuntimeException e) {
            log.warn("Channel rate limiters not initialized: {}", e.toString());
        }
    }
}

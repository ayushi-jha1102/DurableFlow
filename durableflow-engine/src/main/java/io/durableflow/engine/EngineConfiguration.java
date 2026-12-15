package io.durableflow.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.model.event.EventSerializer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Spring configuration for the DurableFlow engine module.
 */
@Configuration
@EnableScheduling
@ComponentScan(basePackageClasses = EngineConfiguration.class)
public class EngineConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ObjectMapper objectMapper() {
        return EventSerializer.createDefaultObjectMapper();
    }

    @Bean
    @ConditionalOnMissingBean
    public EventSerializer eventSerializer(ObjectMapper objectMapper) {
        return new EventSerializer(objectMapper);
    }
}

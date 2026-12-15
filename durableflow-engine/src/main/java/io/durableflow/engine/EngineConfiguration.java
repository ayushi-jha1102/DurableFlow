package io.durableflow.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.model.event.EventSerializer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration for the DurableFlow engine module.
 */
@Configuration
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

package io.durableflow.server;

import io.durableflow.ai.AiConfiguration;
import io.durableflow.engine.EngineConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;

/**
 * Spring Boot entry point for the DurableFlow orchestration server.
 */
@SpringBootApplication
@Import({EngineConfiguration.class, AiConfiguration.class})
@EnableConfigurationProperties(DurableFlowProperties.class)
public class DurableFlowServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(DurableFlowServerApplication.class, args);
    }
}

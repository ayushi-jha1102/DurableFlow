package io.durableflow.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.ai.analyze.FailureAnalysisCache;
import io.durableflow.ai.analyze.FailureAnalysisService;
import io.durableflow.ai.analyze.RedisFailureAnalysisCache;
import io.durableflow.ai.config.AiProperties;
import io.durableflow.ai.generate.WorkflowGenerationService;
import io.durableflow.ai.llm.AiRateLimiter;
import io.durableflow.ai.llm.AnthropicLlmClient;
import io.durableflow.ai.llm.LlmClient;
import io.durableflow.ai.llm.OpenAiCompatibleLlmClient;
import io.durableflow.ai.llm.RedisAiRateLimiter;
import io.durableflow.ai.llm.ResilientLlmClient;
import io.durableflow.ai.redact.Redactor;
import io.durableflow.ai.validation.WorkflowJsonValidator;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration for {@code durableflow-ai}.
 */
@Configuration
@EnableConfigurationProperties(AiProperties.class)
public class AiConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AiRateLimiter aiRateLimiter(AiProperties properties) {
        return new RedisAiRateLimiter(
                properties.redisHost(), properties.redisPort(), properties.rateLimitPerMinute());
    }

    @Bean
    @ConditionalOnMissingBean
    public LlmClient llmClient(
            AiProperties properties,
            ObjectMapper objectMapper,
            AiRateLimiter rateLimiter,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        LlmClient raw = "openai".equalsIgnoreCase(properties.provider())
                ? new OpenAiCompatibleLlmClient(properties, objectMapper)
                : new AnthropicLlmClient(properties, objectMapper);
        MeterRegistry registry = meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new);
        return new ResilientLlmClient(raw, properties, rateLimiter, registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public WorkflowJsonValidator workflowJsonValidator(ObjectMapper objectMapper) {
        return new WorkflowJsonValidator(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public WorkflowGenerationService workflowGenerationService(
            LlmClient llmClient,
            WorkflowJsonValidator validator,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        return new WorkflowGenerationService(
                llmClient, validator, meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new));
    }

    @Bean
    @ConditionalOnMissingBean
    public Redactor redactor() {
        return new Redactor();
    }

    @Bean
    @ConditionalOnMissingBean
    public FailureAnalysisCache failureAnalysisCache(AiProperties properties, ObjectMapper objectMapper) {
        return new RedisFailureAnalysisCache(properties.redisHost(), properties.redisPort(), objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public FailureAnalysisService failureAnalysisService(
            LlmClient llmClient,
            Redactor redactor,
            FailureAnalysisCache cache,
            ObjectMapper objectMapper
    ) {
        return new FailureAnalysisService(llmClient, redactor, cache, objectMapper);
    }
}

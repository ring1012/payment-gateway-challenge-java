package com.checkout.payment.gateway.configuration;

import java.time.Duration;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Application bean configuration.
 */
@Configuration
public class ApplicationConfiguration implements WebMvcConfigurer {

  /**
   * Creates the HTTP client used to call the acquiring bank.
   *
   * @param builder the Spring Boot RestTemplate builder
   * @return the configured RestTemplate
   */
  @Bean
  public RestTemplate restTemplate(RestTemplateBuilder builder) {
    return builder
        .setConnectTimeout(Duration.ofMillis(10000))
        .setReadTimeout(Duration.ofMillis(10000))
        .build();
  }

  /**
   * Exposes the OpenAPI contract files as documentation resources.
   *
   * <p>The specifications live under {@code openapi/} because they drive model
   * generation; they are not general static assets. This mapping makes the
   * merchant contract available to Swagger UI at runtime.
   *
   * @param registry the resource handler registry
   */
  @Override
  public void addResourceHandlers(ResourceHandlerRegistry registry) {
    registry.addResourceHandler("/openapi/**")
        .addResourceLocations("classpath:/openapi/");
  }
}

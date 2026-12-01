package com.example;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AppConfig {

  @Value("${payment.api-key}")
  private String paymentApiKey;

  @Value("${payment.url:}")
  private String paymentUrl;

  @Value("${cache.ttl:30}")
  private int cacheTtl;

  @Value("${mail.host}")
  private String mailHost;

  @Value("${feature.flags.beta:false}")
  private boolean beta;

  @Value("${timeouts.read-ms:500}")
  private int readMs;

  @Value("${redis.password:}")
  private String redisPassword;

  @Value("${shared.region}")
  private String region;

  @Value("${hosts:}")
  private List<String> hosts;
}

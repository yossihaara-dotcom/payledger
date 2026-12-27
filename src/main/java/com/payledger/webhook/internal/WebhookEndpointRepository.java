package com.payledger.webhook.internal;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface WebhookEndpointRepository extends JpaRepository<WebhookEndpointEntity, Long> {

    List<WebhookEndpointEntity> findByActiveTrueOrderByIdAsc();

    boolean existsByMerchantIdAndTargetUrl(String merchantId, String targetUrl);
}

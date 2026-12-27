package com.payledger.webhook.internal;

import com.payledger.shared.TimeConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.Clock;

@Component
public class MockWebhookEndpointBootstrap implements ApplicationRunner {

    private final WebhookEndpointRepository endpointRepository;
    private final String mockOutboundSecret;
    private final Clock clock;

    public MockWebhookEndpointBootstrap(
            WebhookEndpointRepository endpointRepository,
            @Value("${payledger.webhook.mock-outbound-secret}") String mockOutboundSecret,
            Clock clock
    ) {
        this.endpointRepository = endpointRepository;
        this.mockOutboundSecret = mockOutboundSecret;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!endpointRepository.existsByMerchantIdAndTargetUrl(
                MockMerchantWebhookState.MOCK_MERCHANT_ID,
                MockMerchantWebhookState.INTERNAL_URL
        )) {
            endpointRepository.save(new WebhookEndpointEntity(
                    MockMerchantWebhookState.MOCK_MERCHANT_ID,
                    MockMerchantWebhookState.INTERNAL_URL,
                    mockOutboundSecret,
                    true,
                    TimeConfig.nowMicros(clock)
            ));
        }
    }
}

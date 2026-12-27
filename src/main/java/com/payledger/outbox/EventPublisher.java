package com.payledger.outbox;

/**
 * Outbound relay abstraction (DB-backed webhook delivery in MVP;
 * swappable with Kafka/RabbitMQ publisher without changing transfer or outbox core).
 */
public interface EventPublisher {

    PublishResult publish(OutboxEventDto event, int attemptNumber);

    record PublishResult(boolean success, Integer httpStatus, String message) {
        public static PublishResult ok(int httpStatus, String message) {
            return new PublishResult(true, httpStatus, message);
        }

        public static PublishResult failed(Integer httpStatus, String message) {
            return new PublishResult(false, httpStatus, message);
        }
    }
}

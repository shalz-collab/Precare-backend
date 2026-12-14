package com.precare.ai;

import java.time.Duration;
import java.util.List;

/** A chat model behind some API. Implementations are stateless apart from their HTTP client. */
public interface ChatProvider extends AutoCloseable {

    record Turn(boolean fromUser, String text) {
    }

    record Request(String system, List<Turn> history, String message, int maxTokens, double temperature) {
    }

    String name();

    String model();

    /**
     * Returns the reply text, never blank.
     *
     * @throws Failure when the provider could not answer; {@link Failure#cooldown()} says how long to skip it
     */
    String complete(Request request);

    @Override
    default void close() {
    }

    /** Provider-side failure. A zero cooldown means "try the next provider, but this one stays usable". */
    final class Failure extends RuntimeException {
        private final Duration cooldown;

        public Failure(String message, Duration cooldown) {
            super(message);
            this.cooldown = cooldown;
        }

        public Duration cooldown() {
            return cooldown;
        }
    }
}

package com.precare.ai;

import java.time.Duration;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.precare.config.PreCareProperties.AiProvider;

/** Anthropic Claude (paid). Off unless ANTHROPIC_API_KEY is set. */
final class ClaudeProvider implements ChatProvider {

    private final String name;
    private final String model;
    private final AnthropicClient client;

    ClaudeProvider(String name, AiProvider cfg, Duration timeout) {
        this.name = name;
        this.model = cfg.model();
        AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder().apiKey(cfg.apiKey()).timeout(timeout);
        if (cfg.baseUrl() != null && !cfg.baseUrl().isBlank()) {
            builder.baseUrl(cfg.baseUrl());
        }
        this.client = builder.build();
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public String complete(Request request) {
        MessageCreateParams.Builder params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(request.maxTokens())
                .system(request.system())
                // Short conversational answers: low effort keeps latency and cost down.
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
                // If the model declines on policy grounds, let the API retry on a fallback model.
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault();

        // The conversation must start with a user turn.
        boolean started = false;
        for (Turn t : request.history()) {
            if (!started && !t.fromUser()) {
                continue;
            }
            started = true;
            if (t.fromUser()) {
                params.addUserMessage(t.text());
            } else {
                params.addAssistantMessage(t.text());
            }
        }
        params.addUserMessage(request.message());

        BetaMessage response;
        try {
            response = client.beta().messages().create(params.build());
        } catch (AnthropicServiceException e) {
            int status = e.statusCode();
            Duration cooldown = status == 429 ? Duration.ofSeconds(60)
                    : status == 401 || status == 403 ? Duration.ofMinutes(15) : Duration.ofSeconds(30);
            throw new Failure("HTTP " + status, cooldown);
        } catch (AnthropicException e) {
            throw new Failure("unreachable or timed out", Duration.ofSeconds(30));
        }
        if (response.stopReason().map(BetaStopReason.REFUSAL::equals).orElse(false)) {
            throw new Failure("declined", Duration.ZERO);
        }
        String text = response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(t -> t.text())
                .reduce("", String::concat)
                .strip();
        if (text.isEmpty()) {
            throw new Failure("empty reply", Duration.ZERO);
        }
        return text;
    }

    @Override
    public void close() {
        client.close();
    }
}

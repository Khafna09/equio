package com.equio.backend.emailintake.infrastructure;

import com.equio.backend.emailintake.services.EmailCandidateService;
import com.equio.backend.emailintake.services.PostalDeliveryQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "app.email.postal.enabled", havingValue = "true")
public class PostalDeliveryWorker {
    private static final Logger log = LoggerFactory.getLogger(PostalDeliveryWorker.class);
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private final PostalDeliveryQueue queue;
    private final EmailCandidateService candidates;
    private final ObjectMapper json;
    private final RestClient postal;
    private final PostalInboxRoutes routes;

    public PostalDeliveryWorker(PostalDeliveryQueue queue, EmailCandidateService candidates, ObjectMapper json,
                                @Value("${EQUIO_POSTAL_API_KEY}") String key, PostalInboxRoutes routes) {
        if (key.isBlank()) throw new IllegalArgumentException("Postal API key is required");
        this.queue = queue;
        this.candidates = candidates;
        this.json = json;
        this.routes = routes;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(8));
        this.postal = RestClient.builder().baseUrl("https://api.postal.so").requestFactory(factory)
                .defaultHeaders(headers -> headers.setBearerAuth(key)).build();
    }

    @Scheduled(fixedDelayString = "${app.email.postal.poll-delay-ms:5000}")
    public void processNext() {
        for (var route : routes.all()) processRoute(route);
    }

    private void processRoute(PostalInboxRoutes.Route route) {
        long owner = route.owner();
        UUID inbox = route.inbox();
        queue.claim(owner, inbox).ifPresent(claim -> {
            String stage = "fetch";
            try {
                var message = postal.get().uri("/emails/receiving/{id}", claim.emailId())
                        .exchange((request, response) -> {
                            if (!response.getStatusCode().is2xxSuccessful()) {
                                throw new PostalHttpFailure(response.getStatusCode().value());
                            }
                            byte[] body = response.getBody().readNBytes(MAX_RESPONSE_BYTES + 1);
                            if (body.length > MAX_RESPONSE_BYTES) return null;
                            var payload = json.readTree(body);
                            if (payload == null || !payload.isObject()) throw new IllegalStateException("Invalid Postal response");
                            return payload;
                        });
                stage = "classify-and-save";
                EmailCandidateService.Result result;
                if (message == null || !claim.emailId().toString().equals(message.path("id").asString())
                                    || !inbox.toString().equals(message.path("inbox_id").asString())) {
                    result = EmailCandidateService.Result.NEEDS_REVIEW;
                } else if (!message.path("otp_token").isNull() && !message.path("otp_token").isMissingNode()) {
                    result = EmailCandidateService.Result.IGNORED;
                } else {
                    result = candidates.processIncoming(owner, fingerprint(inbox, claim.emailId()),
                            message.path("subject").asString(null), message.path("text").asString(null),
                            message.path("html").asString(null));
                }
                stage = "finish";
                queue.finish(owner, inbox, claim, result);
            } catch (RuntimeException ex) {
                // Exception messages may include HTTP response bodies or database values.
                log.warn("Postal delivery processing failed; stage={} attempt={} diagnostic={}",
                        stage, claim.attempt(), diagnostic(ex));
            }
        });
    }

    static String diagnostic(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; depth < 12 && cause != null; depth++) {
            if (cause instanceof PostalHttpFailure postalFailure) return "http-" + postalFailure.status;
            if (cause instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().matches("[A-Z0-9]{5}")) {
                return "sql-" + sql.getSQLState();
            }
            if (cause.getCause() == null) return cause.getClass().getSimpleName();
            cause = cause.getCause();
        }
        return failure.getClass().getSimpleName();
    }

    private static final class PostalHttpFailure extends RuntimeException {
        private final int status;

        private PostalHttpFailure(int status) {
            this.status = status;
        }
    }

    private static String fingerprint(UUID inbox, UUID message) {
        try {
            byte[] id = ("postal:" + inbox + ":" + message).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(id));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}

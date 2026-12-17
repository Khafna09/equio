package com.equio.backend.insights.infrastructure;

import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.domain.SemanticHabitClient;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class JevHabitClientTest {
    private static final String ENDPOINT = "https://api.typesafe.ai/v1/systemone";

    @Test
    void validatesWellFormedSameHabitResponseAndUsageTokens() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        JevHabitClient client = new JevHabitClient(ENDPOINT, "test-secret-key", builder.build(), 0L);

        server.expect(once(), requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-secret-key"))
                .andExpect(content().string(containsString("\"cand_1\"")))
                .andExpect(content().string(not(containsString("user@example.com"))))
                .andRespond(withSuccess("""
                        {
                          "answers": {
                            "q1": {
                              "type": "choice",
                              "choice": "same_habit",
                              "confidence": 0.91,
                              "probabilities": {
                                "same_habit": 0.95,
                                "related_but_distinct": 0.03,
                                "different": 0.01,
                                "insufficient_evidence": 0.01
                              }
                            }
                          },
                          "usage": { "input_tokens": 310, "output_tokens": 42 }
                        }
                        """, MediaType.APPLICATION_JSON));

        var resp = client.evaluate(sampleRequest());
        server.verify();
        assertTrue(resp.available());
        assertEquals(310, resp.billedInputTokens());
        assertEquals(42, resp.billedOutputTokens());
        var verdict = resp.verdicts().get("q1");
        assertTrue(verdict.valid());
        assertEquals(RadarTypes.SemanticLabel.SAME_HABIT, verdict.label());
        assertEquals(0.95, verdict.chosenProbability(), 0.0001);
        assertEquals(0.92, verdict.margin(), 0.0001);
    }

    @Test
    void rejectsCorruptedProbabilityDistributionsAndInvalidChoices() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        JevHabitClient client = new JevHabitClient(ENDPOINT, "test-secret-key", builder.build(), 0L);

        server.expect(once(), requestTo(ENDPOINT))
                .andRespond(withSuccess("""
                        {
                          "answers": {
                            "q1": {
                              "type": "choice",
                              "choice": "same_habit",
                              "confidence": 0.95,
                              "probabilities": {
                                "same_habit": 0.40,
                                "different": 0.60
                              }
                            }
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        var resp = client.evaluate(sampleRequest());
        server.verify();
        assertTrue(resp.available());
        assertNull(resp.billedInputTokens());
        assertFalse(resp.verdicts().get("q1").valid());
        assertEquals(RadarTypes.SemanticLabel.ABSTAINED, resp.verdicts().get("q1").label());
    }

    @Test
    void retriesRateLimit429ButNeverRetriesUnauthorized401() {
        RestClient.Builder retryBuilder = RestClient.builder();
        MockRestServiceServer retryServer = MockRestServiceServer.bindTo(retryBuilder).build();
        JevHabitClient retryClient = new JevHabitClient(ENDPOINT, "test-secret-key", retryBuilder.build(), 0L);

        retryServer.expect(once(), requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        retryServer.expect(once(), requestTo(ENDPOINT)).andRespond(withSuccess("""
                {
                  "answers": {
                    "q1": {
                      "type": "choice",
                      "choice": "different",
                      "confidence": 0.90,
                      "probabilities": {
                        "same_habit": 0.02,
                        "related_but_distinct": 0.03,
                        "different": 0.94,
                        "insufficient_evidence": 0.01
                      }
                    }
                  }
                }
                """, MediaType.APPLICATION_JSON));

        var recovered = retryClient.evaluate(sampleRequest());
        retryServer.verify();
        assertTrue(recovered.available());
        assertEquals(RadarTypes.SemanticLabel.DIFFERENT, recovered.verdicts().get("q1").label());

        // 401 must fail immediately without retry!
        RestClient.Builder authBuilder = RestClient.builder();
        MockRestServiceServer authServer = MockRestServiceServer.bindTo(authBuilder).build();
        JevHabitClient authClient = new JevHabitClient(ENDPOINT, "bad-key", authBuilder.build(), 0L);
        authServer.expect(times(1), requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        var unauthorized = authClient.evaluate(sampleRequest());
        authServer.verify();
        assertFalse(unauthorized.available());
        assertEquals("CLIENT_ERROR_401", unauthorized.failureReason());
    }

    private SemanticHabitClient.SemanticBatchRequest sampleRequest() {
        return new SemanticHabitClient.SemanticBatchRequest(
                "jev-latest",
                SemanticHabitClient.PROMPT_VERSION,
                List.of(new SemanticHabitClient.PairQuestion(
                        "q1", "cand_1", "Latte", "Alimentación", "grp_1", "Café", List.of("Café"), "Alimentación"))
        );
    }
}

package com.deepwater.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** Every API error has one shape (RFC 9457 problem detail) and carries the request id that is also in the logs. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class ProblemDetailsTest {
    @Autowired
    TestRestTemplate http;

    @Test
    void anExpectedErrorIsAProblemDetailWithTheRequestId() {
        var response = http.exchange("/api/v1/exam/polish-b1/attempts", HttpMethod.GET, HttpEntity.EMPTY, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        String requestId = response.getHeaders().getFirst("X-Request-Id");
        assertThat(requestId).isNotBlank();
        assertThat(response.getBody())
                .containsEntry("status", 401)
                .containsEntry("detail", "Sign in to continue.")
                .containsEntry("requestId", requestId);
    }

    @Test
    void aSafeIncomingRequestIdIsKeptAndAnUnsafeOneIsReplaced() {
        HttpHeaders safe = new HttpHeaders();
        safe.set("X-Request-Id", "proxy-1234abcd");
        assertThat(http.exchange("/api/v1/pricing", HttpMethod.GET, new HttpEntity<>(safe), String.class)
                        .getHeaders()
                        .getFirst("X-Request-Id"))
                .isEqualTo("proxy-1234abcd");

        HttpHeaders unsafe = new HttpHeaders();
        unsafe.set("X-Request-Id", "fake line\tINFO admin signed in");
        assertThat(http.exchange("/api/v1/pricing", HttpMethod.GET, new HttpEntity<>(unsafe), String.class)
                        .getHeaders()
                        .getFirst("X-Request-Id"))
                .doesNotContain("admin")
                .hasSize(36);
    }

    @Test
    void aMalformedBodyIsAProblemDetailToo() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        var response =
                http.exchange("/api/v1/auth/login", HttpMethod.POST, new HttpEntity<>("{not json", headers), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsKeys("title", "status", "requestId");
    }
}

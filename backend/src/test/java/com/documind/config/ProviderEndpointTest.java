package com.documind.config;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ProviderEndpointTest {
    @Test void rejectsCredentialBearingMalformedAndRemotePlaintextUrlsWithoutEchoingThem() {
        for(String url:List.of("http://remote.example","https://secret@example.test","https://example.test?key=secret","https://example.test#secret","https://[secret","file:///secret","https://example.test:99999")) {
            assertThatThrownBy(()->ProviderEndpoint.require(url)).isInstanceOf(IllegalStateException.class).hasMessageNotContaining("secret").hasNoCause();
        }
    }
    @Test void allowsExplicitHttpsAndLocalProtocolFixtures() {
        for(String url:List.of("https://api.example.test/v1","http://127.0.0.1:1234","http://localhost:1234","http://[::1]:1234"))assertThat(ProviderEndpoint.require(url)).hasToString(url);
    }
}

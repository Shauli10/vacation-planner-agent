/*
 * Copyright 2024-2026 Embabel Pty Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.shauli.vacationplanner;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import com.embabel.agent.spi.support.springai.SpringAiLlmService;
import com.embabel.common.ai.model.ModelProvider;
import com.embabel.common.ai.model.ModelSelectionCriteria;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shauli.vacationplanner.location.LocationIndex;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"embabel.vacation.providers.mode=stub", "OPENROUTER_API_KEY=router-test-key",
		"OPENROUTER_MODEL=test-provider/test-model", "OPENAI_API_KEY=other-test-key",
		"OPENAI_BASE_URL=http://127.0.0.1:1"})
@ActiveProfiles("openrouter")
class OpenRouterIntegrationTest {

	private static final AtomicReference<String> authorization = new AtomicReference<>();
	private static final AtomicReference<String> requestBody = new AtomicReference<>();
	private static final HttpServer server = startServer();

	@MockitoBean
	private LocationIndex locationIndex;

	@Autowired
	private SpringAiLlmService openRouterLlm;

	@Autowired
	private ModelProvider modelProvider;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("embabel.vacation.openrouter.base-url",
				() -> "http://127.0.0.1:" + server.getAddress().getPort() + "/api");
	}

	@AfterAll
	static void closeServer() {
		server.stop(0);
	}

	@Test
	void sendsSelectedModelAndOpenRouterKeyToChatCompletions() throws Exception {
		assertThat(openRouterLlm.getName()).isEqualTo("test-provider/test-model");
		assertThat(openRouterLlm.getProvider()).isEqualTo("OpenRouter");
		assertThat(openRouterLlm.getPricingModel()).isNull();
		assertThat(modelProvider.getLlm(ModelSelectionCriteria.getPlatformDefault())).isSameAs(openRouterLlm);
		assertThat(modelProvider.getLlm(ModelSelectionCriteria.byRole("cheapest"))).isSameAs(openRouterLlm);
		assertThat(openRouterLlm.getChatModel().call("Hello")).isEqualTo("Hello from OpenRouter");
		assertThat(authorization.get()).isEqualTo("Bearer router-test-key");
		assertThat(new ObjectMapper().readTree(requestBody.get()).path("model").asText())
				.isEqualTo("test-provider/test-model");
	}

	private static HttpServer startServer() {
		try {
			var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/api/v1/chat/completions", exchange -> {
				authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
				requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				byte[] response = """
						{"id":"test","object":"chat.completion","created":1,"model":"test-provider/test-model",
						"choices":[{"index":0,"message":{"role":"assistant","content":"Hello from OpenRouter"},"finish_reason":"stop"}],
						"usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
						"""
						.getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().set("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, response.length);
				try (var output = exchange.getResponseBody()) {
					output.write(response);
				}
			});
			server.start();
			return server;
		} catch (IOException e) {
			throw new IllegalStateException("Could not start mock OpenRouter server", e);
		}
	}
}

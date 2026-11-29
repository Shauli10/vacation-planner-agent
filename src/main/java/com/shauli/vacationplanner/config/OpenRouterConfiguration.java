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
package com.shauli.vacationplanner.config;

import java.util.Map;

import com.embabel.agent.openai.OpenAiCompatibleModelFactory;
import com.embabel.agent.openai.StandardOpenAiOptionsConverter;
import com.embabel.agent.spi.support.springai.SpringAiLlmService;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration(proxyBeanMethods = false)
@Profile("openrouter")
public class OpenRouterConfiguration {

	@Bean
	SpringAiLlmService openRouterLlm(@Value("${OPENROUTER_API_KEY:}") String apiKey,
			@Value("${embabel.models.default-llm}") String model,
			@Value("${embabel.vacation.openrouter.base-url:https://openrouter.ai/api}") String baseUrl,
			ObjectProvider<ObservationRegistry> observationRegistry,
			@Qualifier("aiModelRestClientBuilder") ObjectProvider<RestClient.Builder> restClientBuilder,
			@Qualifier("aiModelWebClientBuilder") ObjectProvider<WebClient.Builder> webClientBuilder) {
		if (!StringUtils.hasText(apiKey)) {
			throw new IllegalStateException("OPENROUTER_API_KEY must be set when the openrouter profile is enabled");
		}
		if (!StringUtils.hasText(model)) {
			throw new IllegalStateException("The OpenRouter model must not be blank");
		}
		var factory = new OpenRouterModelFactory(baseUrl, apiKey,
				observationRegistry.getIfUnique(() -> ObservationRegistry.NOOP), restClientBuilder, webClientBuilder);
		return factory.createModel(model);
	}

	private static final class OpenRouterModelFactory extends OpenAiCompatibleModelFactory {

		private OpenRouterModelFactory(String baseUrl, String apiKey, ObservationRegistry registry,
				ObjectProvider<RestClient.Builder> restClientBuilder,
				ObjectProvider<WebClient.Builder> webClientBuilder) {
			super(baseUrl, apiKey, null, null, Map.of(), registry, restClientBuilder, webClientBuilder);
		}

		private SpringAiLlmService createModel(String model) {
			var chatModel = chatModelOf(model, RetryTemplate.builder().maxAttempts(1).build());
			return new SpringAiLlmService(model, "OpenRouter", chatModel, StandardOpenAiOptionsConverter.INSTANCE,
					null);
		}
	}
}

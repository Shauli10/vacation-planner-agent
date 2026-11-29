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

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class OpenRouterConfigurationTest {

	@Test
	void enabledProfileRejectsMissingKey() {
		new ApplicationContextRunner().withUserConfiguration(OpenRouterConfiguration.class)
				.withPropertyValues("spring.profiles.active=openrouter", "OPENROUTER_API_KEY=",
						"embabel.models.default-llm=test-model")
				.run(context -> assertThat(context.getStartupFailure())
						.hasRootCauseMessage("OPENROUTER_API_KEY must be set when the openrouter profile is enabled"));
	}

	@Test
	void disabledProfileDoesNotRequireKey() {
		new ApplicationContextRunner().withUserConfiguration(OpenRouterConfiguration.class)
				.withPropertyValues("OPENROUTER_API_KEY=").run(context -> {
					assertThat(context).hasNotFailed();
					assertThat(context).doesNotHaveBean("openRouterLlm");
				});
	}
}

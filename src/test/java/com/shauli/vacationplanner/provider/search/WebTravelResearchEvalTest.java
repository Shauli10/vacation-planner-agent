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
package com.shauli.vacationplanner.provider.search;

import com.embabel.agent.api.common.AgentPlatformTypedOps;
import com.embabel.agent.core.AgentPlatform;
import com.embabel.agent.core.ProcessOptions;
import com.shauli.vacationplanner.location.LocationIndex;
import com.shauli.vacationplanner.model.VacationPlanModels.DestinationOptions;
import com.shauli.vacationplanner.model.VacationPlanModels.TripRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest(properties = {"embabel.vacation.providers.mode=hybrid",
		"embabel.agent.platform.llm-operations.data-binding.max-attempts=1"})
@Import(WebTravelResearchEvalTest.SearchFixture.class)
@EnabledIfEnvironmentVariable(named = "RUN_LLM_EVALS", matches = "true")
class WebTravelResearchEvalTest {

	@MockitoBean
	private LocationIndex locationIndex;

	@Autowired
	private AgentPlatform platform;

	@Test
	void realLlmUsesSearchEvidenceForNamedDestinationsAndCitations() {
		var request = new TripRequest("NJ", null, LocalDate.of(2026, 12, 22), LocalDate.of(2026, 12, 30), 4, "family",
				8000, 10000, "USD", List.of("some place warm"), List.of());
		var options = new AgentPlatformTypedOps(platform).transform(request, DestinationOptions.class,
				new ProcessOptions());
		assertThat(options.items()).isNotEmpty();
		assertThat(options.items()).allSatisfy(destination -> {
			assertThat(destination.name()).isIn("Puerto Rico", "San Juan");
			assertThat(destination.sourceUrls()).containsOnly("https://www.discoverpuertorico.com/");
		});
		assertThat(options.warnings()).isNotEmpty();
	}

	@TestConfiguration
	static class SearchFixture {
		@Bean
		@Primary
		SerpApiSearchClient fixtureSearchClient() {
			var builder = RestClient.builder().baseUrl("https://serpapi.com");
			var server = MockRestServiceServer.bindTo(builder).build();
			server.expect(queryParam("engine", "google"))
					.andRespond(withSuccess(
							"""
									{"organic_results":[{"title":"Puerto Rico travel information",
									"link":"https://www.discoverpuertorico.com/",
									"snippet":"Puerto Rico is a Caribbean island with warm December weather and beaches. San Juan is its capital. Families can explore beaches and historic sites."}]}
									""",
							MediaType.APPLICATION_JSON));
			return new SerpApiSearchClient(builder.build(), "test-placeholder");
		}
	}
}

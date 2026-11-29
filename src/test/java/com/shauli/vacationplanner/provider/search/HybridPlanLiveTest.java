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
import com.embabel.agent.domain.io.UserInput;
import com.shauli.vacationplanner.location.LocationIndex;
import com.shauli.vacationplanner.model.VacationPlanModels.TripPlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"embabel.vacation.providers.mode=hybrid",
		"embabel.agent.platform.llm-operations.data-binding.max-attempts=1"})
@EnabledIfEnvironmentVariable(named = "RUN_LLM_EVALS", matches = "true")
@EnabledIfEnvironmentVariable(named = "SERPAPI_API_KEY", matches = ".+")
class HybridPlanLiveTest {

	@MockitoBean
	private LocationIndex locationIndex;

	@Autowired
	private AgentPlatform platform;

	@Test
	void realSearchAndLlmProduceSourcedPlanInsteadOfVagueDestination() {
		var plan = new AgentPlatformTypedOps(platform).transform(new UserInput(
				"We live in Newark. Take 2 adults and 2 kids ages 12 and 14 to some place warm from 2026-12-22 to 2026-12-30. Budget 10000 USD."),
				TripPlan.class, new ProcessOptions());
		assertThat(plan.selectedDestination()).isNotNull();
		assertThat(plan.selectedDestination().name()).doesNotContainIgnoringCase("some place warm");
		assertThat(plan.selectedDestination().sourceUrls()).isNotEmpty();
		assertThat(plan.dailyPlans()).isNotEmpty();
		assertThat(plan.dailyPlans()).anySatisfy(day -> assertThat(day.activities()).isNotEmpty());
		assertThat(plan.dailyPlans()).allSatisfy(day -> assertThat(day.activities())
				.allSatisfy(activity -> assertThat(activity.sourceUrl()).startsWith("http")));
		assertThat(plan.flights()).isNotEmpty().allSatisfy(flight -> {
			assertThat(flight.carrier()).doesNotStartWith("SAMPLE");
			assertThat(flight.observedAt()).isNotNull();
		});
		assertThat(plan.hotels()).isNotEmpty().allSatisfy(hotel -> {
			assertThat(hotel.name()).doesNotStartWith("SAMPLE");
			assertThat(hotel.observedAt()).isNotNull();
		});
	}
}

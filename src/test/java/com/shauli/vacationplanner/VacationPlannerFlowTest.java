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

import com.embabel.agent.core.ActionInvocation;
import com.embabel.agent.core.AgentPlatform;
import com.embabel.agent.core.ProcessOptions;
import com.embabel.agent.domain.io.UserInput;
import com.shauli.vacationplanner.location.LocationIndex;
import com.shauli.vacationplanner.model.VacationPlanModels.TripPlan;
import com.shauli.vacationplanner.model.VacationPlanModels.TripRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"embabel.vacation.providers.mode=stub"})
class VacationPlannerFlowTest {

	@MockitoBean
	private LocationIndex locationIndex;

	@Autowired
	private AgentPlatform platform;

	@Test
	void plannerReturnsValidationErrorWithoutResearch() {
		var request = new TripRequest(null, "Barcelona", LocalDate.of(2027, 2, 20), LocalDate.of(2027, 2, 22), 0,
				"family", 0, 0, "USD", List.of(), List.of());
		var process = run(request);
		var plan = process.resultOfType(TripPlan.class);

		assertThat(plan.status()).isEqualTo("VALIDATION_FAILED");
		assertThat(plan.validationErrors()).singleElement().satisfies(error -> {
			assertThat(error.field()).isEqualTo("origin");
			assertThat(error.message()).contains("departure city or airport");
		});
		assertThat(plan.budget()).isNull();
		assertThat(plan.warnings()).isEmpty();
		assertThat(process.getHistory()).extracting(ActionInvocation::getActionName)
				.anySatisfy(name -> assertThat(name).contains("validateTripRequest"))
				.anySatisfy(name -> assertThat(name).contains("planTrip")).hasSize(2);
		assertThat(process.getLlmInvocations()).isEmpty();
	}

	@Test
	void plannerProducesPlanForValidRequest() {
		var request = new TripRequest("Boston", "Prague", LocalDate.of(2027, 2, 20), LocalDate.of(2027, 2, 22), 2,
				"couple", 0, 2000, "USD", List.of(), List.of());
		var plan = run(request).resultOfType(TripPlan.class);
		assertThat(plan.status()).isEqualTo("COMPLETED");
		assertThat(plan.selectedDestination()).isNotNull();
		assertThat(plan.flights()).isNotEmpty();
		assertThat(plan.hotels()).isNotEmpty();
		assertThat(plan.budget().total()).isGreaterThan(0);
	}

	private com.embabel.agent.core.AgentProcess run(TripRequest request) {
		var agent = platform.agents().stream().filter(candidate -> candidate.getName().contains("VacationPlannerAgent"))
				.findFirst().orElseThrow();
		return platform.runAgentFrom(agent, new ProcessOptions(),
				Map.of("input", new UserInput("Family trip to Barcelona"), "request", request));
	}
}

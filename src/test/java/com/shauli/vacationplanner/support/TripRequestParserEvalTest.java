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
package com.shauli.vacationplanner.support;

import com.embabel.agent.api.common.AgentPlatformTypedOps;
import com.embabel.agent.core.AgentPlatform;
import com.embabel.agent.core.ProcessOptions;
import com.embabel.agent.domain.io.UserInput;
import com.shauli.vacationplanner.location.LocationIndex;
import com.shauli.vacationplanner.model.VacationPlanModels.TripRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDate;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"embabel.agent.platform.llm-operations.prompts.default-timeout=240s",
		"embabel.agent.platform.llm-operations.data-binding.max-attempts=2"})
@EnabledIfEnvironmentVariable(named = "RUN_LLM_EVALS", matches = "true")
class TripRequestParserEvalTest {

	@MockitoBean
	private LocationIndex locationIndex;

	@Autowired
	private AgentPlatform platform;

	@Test
	void vagueDestinationIsAPreferenceNotAPlace() {
		TripRequest request = new AgentPlatformTypedOps(platform).transform(new UserInput(
				"We live in NJ. Take 2 adults and 2 kids to some place warm from 2026-12-22 to 2026-12-30. Budget 10000 USD."),
				TripRequest.class, new ProcessOptions());
		assertThat(request.destination()).isNull();
		assertThat(request.preferences())
				.anySatisfy(preference -> assertThat(preference.toLowerCase(java.util.Locale.ROOT)).contains("warm"));
		assertThat(request.origin()).isEqualTo("NJ");
		assertThat(request.travelers()).isEqualTo(4);
	}

	@Test
	void extractsAdultAndChildCountsAndAges() {
		TripRequest request = new AgentPlatformTypedOps(platform).transform(new UserInput(
				"From Newark to San Juan from 2026-12-22 to 2026-12-30 for 2 adults and 2 kids ages 12 and 14."),
				TripRequest.class, new ProcessOptions());
		assertThat(request.adults()).isEqualTo(2);
		assertThat(request.children()).isEqualTo(2);
		assertThat(request.childrenAges()).containsExactlyInAnyOrder(12, 14);
	}

	@ParameterizedTest(name = "{index} => {0}")
	@MethodSource("parserEvals")
	void parse_withConfiguredLlm_extractsCoreTripFields(String input, String expectedOrigin, String expectedDestination,
			int expectedTravelers, double expectedBudgetMax, String expectedCurrency, LocalDate expectedStart,
			LocalDate expectedEnd) {
		TripRequest request = new AgentPlatformTypedOps(platform).transform(new UserInput(input), TripRequest.class,
				new ProcessOptions());

		assertThat(request.origin()).isEqualTo(expectedOrigin);
		assertThat(request.destination()).isEqualTo(expectedDestination);
		assertThat(request.travelers()).isEqualTo(expectedTravelers);
		assertThat(request.budgetMax()).isEqualTo(expectedBudgetMax);
		assertThat(request.currency()).isEqualTo(expectedCurrency);
		assertThat(request.startDate()).isEqualTo(expectedStart);
		assertThat(request.endDate()).isEqualTo(expectedEnd);
	}

	private static Stream<Arguments> parserEvals() {
		return Stream.of(Arguments.of(
				"Plan a trip from Newark to Puerto Rico from 2026-12-22 to 2026-12-30 for 2 adults and 2 kids ages 12 and 14 with budget 10000 USD",
				"Newark", "Puerto Rico", 4, 10000.0, "USD", LocalDate.of(2026, 12, 22), LocalDate.of(2026, 12, 30)),
				Arguments.of(
						"We live in NJ and want to go away someplace warm (Puerto Rico, Punta Cana, Cancun) starting before Christmas and ending before new years. We are a family of 4, 2 adults and 2 kids aged 12 and 14. Our budget for the whole thing is up to 10k",
						"NJ", "Puerto Rico", 4, 10000.0, "USD", null, null),
				Arguments.of(
						"Trip from Boston to Lisbon from 2026-04-10 to 2026-04-15 for 3 travelers with $12,500 budget",
						"Boston", "Lisbon", 3, 12500.0, "USD", LocalDate.of(2026, 4, 10), LocalDate.of(2026, 4, 15)),
				Arguments.of(
						"Plan a vacation from Berlin to Madrid from 2026-07-01 to 2026-07-08 for 2 adults with budget 7.5k eur",
						"Berlin", "Madrid", 2, 7500.0, "EUR", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 8)));
	}
}

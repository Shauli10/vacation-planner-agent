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

import com.shauli.vacationplanner.model.VacationPlanModels.TripRequest;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebTravelResearchTest {

	private final List<SerpApiSearchClient.SearchResult> results = List
			.of(new SerpApiSearchClient.SearchResult("Travel guide", "https://example.org/travel", "Beaches"));

	@Test
	void mapsCitationsToActualSearchLinks() {
		assertThat(WebTravelResearch.sourceUrls(List.of(0, 0), results)).containsExactly("https://example.org/travel");
	}

	@Test
	void rejectsMissingAndInventedCitations() {
		for (List<Integer> indexes : Arrays.asList(null, List.<Integer>of(), List.of(-1), List.of(1))) {
			assertThatThrownBy(() -> WebTravelResearch.sourceUrls(indexes, results))
					.isInstanceOf(IllegalStateException.class).hasMessageContaining("source references");
		}
	}

	@Test
	void buildsConciseDestinationQueries() {
		var dates = java.time.LocalDate.of(2027, 2, 20);
		var named = new TripRequest("Newark", "Barcelona", dates, dates.plusDays(2), 4, "family", 0, 0, "USD",
				List.of(), List.of());
		var open = new TripRequest("Newark", null, dates, dates.plusDays(2), 4, "family", 0, 0, "USD",
				List.of("warm beaches"), List.of());
		assertThat(WebTravelResearch.destinationQuery(named)).isEqualTo("Barcelona travel guide");
		assertThat(WebTravelResearch.destinationQuery(open)).isEqualTo("vacation destinations warm beaches");
	}
}

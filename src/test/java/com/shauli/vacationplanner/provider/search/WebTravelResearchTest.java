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

import com.embabel.agent.api.common.OperationContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.model.VacationPlanModels.TripRequest;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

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

	@Test
	void acceptsJsonArrayOfCandidateIndexes() throws Exception {
		var result = new ObjectMapper().readValue("{\"items\":[2,1]}", WebTravelResearch.AttractionResearch.class);
		assertThat(result.items()).containsExactly(2, 1);
	}

	@Test
	void selectsOnlyMapsCandidatesInModelOrderAndRetainsTheirMetadata() {
		var maps = mock(SerpApiMapsAttractions.class);
		var client = mock(SerpApiSearchClient.class);
		var context = mock(OperationContext.class, RETURNS_DEEP_STUBS);
		var destination = new VacationPlanModels.DestinationOption("San Juan", "Puerto Rico", "", 0);
		var dates = java.time.LocalDate.of(2027, 2, 20);
		var request = new TripRequest("Newark", "San Juan", dates, dates.plusDays(2), 3, "family", 0, 0, "USD",
				List.of("things teenage children would enjoy"), List.of("outdoors"), 1, 2, List.of(14, 16));
		var park = new VacationPlanModels.AttractionOption("Adventure park", "Park", 0, 0, "https://example.org/park",
				4.7, 120, "Zip lines", "https://images.example.org/park.jpg");
		var distillery = new VacationPlanModels.AttractionOption("Distillery", "Distillery", 0, 0,
				"https://example.org/distillery");
		var museum = new VacationPlanModels.AttractionOption("Museum", "Museum", 0, 0, "https://example.org/museum");
		when(maps.search(destination, request.preferences())).thenReturn(new VacationPlanModels.AttractionOptions(
				List.of(distillery, museum, park), List.of("distance warning")));
		when(context.ai().withDefaultLlm().createObject(anyString(), eq(WebTravelResearch.AttractionResearch.class)))
				.thenReturn(new WebTravelResearch.AttractionResearch(List.of(2, 1)));

		var result = new WebTravelResearch(client, maps).attractions(request, destination, context);

		assertThat(result.items()).containsExactly(park, museum);
		assertThat(result.warnings()).contains("distance warning")
				.anySatisfy(w -> assertThat(w).contains("suitability", "not independently verified"));
		var prompt = org.mockito.ArgumentCaptor.forClass(String.class);
		verify(context.ai().withDefaultLlm()).createObject(prompt.capture(),
				eq(WebTravelResearch.AttractionResearch.class));
		assertThat(prompt.getValue()).contains("teenage children", "outdoors", "[14, 16]", "Distillery",
				"Adventure park", "Zip lines", "integer");
		verify(maps).search(destination, request.preferences());
		verifyNoInteractions(client);
	}

	@Test
	void handlesEmptyCandidatesAndEmptySelectionsExplicitly() {
		var maps = mock(SerpApiMapsAttractions.class);
		var context = mock(OperationContext.class, RETURNS_DEEP_STUBS);
		var destination = new VacationPlanModels.DestinationOption("San Juan", "Puerto Rico", "", 0);
		var dates = java.time.LocalDate.of(2027, 2, 20);
		var request = new TripRequest("Newark", "San Juan", dates, dates.plusDays(2), 2, "family", 0, 0, "USD",
				List.of("teenagers"), List.of());
		var research = new WebTravelResearch(mock(SerpApiSearchClient.class), maps);
		var empty = new VacationPlanModels.AttractionOptions(List.of(), List.of("Maps unavailable"));
		when(maps.search(destination, request.preferences())).thenReturn(empty,
				new VacationPlanModels.AttractionOptions(List.of(new VacationPlanModels.AttractionOption("Distillery",
						"Distillery", 0, 0, "https://example.org")), List.of()));
		assertThat(research.attractions(request, destination, context)).isSameAs(empty);
		verifyNoInteractions(context);
		when(context.ai().withDefaultLlm().createObject(anyString(), eq(WebTravelResearch.AttractionResearch.class)))
				.thenReturn(new WebTravelResearch.AttractionResearch(List.of()));
		var result = research.attractions(request, destination, context);
		assertThat(result.items()).isEmpty();
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("No attraction candidates"));
	}

	@Test
	void rejectsMissingInventedAndDuplicateCandidateIndexes() {
		var maps = mock(SerpApiMapsAttractions.class);
		var context = mock(OperationContext.class, RETURNS_DEEP_STUBS);
		var destination = new VacationPlanModels.DestinationOption("San Juan", "Puerto Rico", "", 0);
		var dates = java.time.LocalDate.of(2027, 2, 20);
		var request = new TripRequest("Newark", "San Juan", dates, dates.plusDays(2), 2, "family", 0, 0, "USD",
				List.of("teenagers"), List.of());
		when(maps.search(destination, request.preferences())).thenReturn(new VacationPlanModels.AttractionOptions(
				List.of(new VacationPlanModels.AttractionOption("Park", "Park", 0, 0, "https://example.org"))));
		var research = new WebTravelResearch(mock(SerpApiSearchClient.class), maps);
		for (var items : List.of(List.of(-1), List.of(1), Arrays.asList((Integer) null), List.of(0, 0))) {
			when(context.ai().withDefaultLlm().createObject(anyString(),
					eq(WebTravelResearch.AttractionResearch.class)))
					.thenReturn(new WebTravelResearch.AttractionResearch(items));
			assertThatThrownBy(() -> research.attractions(request, destination, context))
					.isInstanceOf(IllegalStateException.class).hasMessageContaining("candidate index");
		}
		when(context.ai().withDefaultLlm().createObject(anyString(), eq(WebTravelResearch.AttractionResearch.class)))
				.thenReturn(new WebTravelResearch.AttractionResearch(null));
		assertThatThrownBy(() -> research.attractions(request, destination, context))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("no candidate list");
	}
}

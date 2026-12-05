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

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.embabel.agent.domain.io.UserInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shauli.vacationplanner.VacationPlannerAgent;
import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.stub.StubAttractionsProvider;
import com.shauli.vacationplanner.provider.stub.StubDestinationInsightProvider;
import com.shauli.vacationplanner.provider.stub.StubFlightsProvider;
import com.shauli.vacationplanner.provider.stub.StubHotelsProvider;
import com.shauli.vacationplanner.support.BudgetCalculator;
import com.shauli.vacationplanner.support.ItineraryBuilder;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class SerpApiMapsRestaurantsTest {
	private final ObjectMapper json = new ObjectMapper();
	private final SerpApiSearchClient client = mock(SerpApiSearchClient.class);
	private final VacationPlannerProperties properties = new VacationPlannerProperties();
	private final SerpApiMapsRestaurants provider = new SerpApiMapsRestaurants(client, properties);
	private final VacationPlanModels.DestinationOption destination = new VacationPlanModels.DestinationOption(
			"San Juan", "Puerto Rico", "", 0);

	@Test
	void searchesRestaurantsAndFiltersInvalidClosedDistantAndDuplicateResults() throws Exception {
		when(client.locations(any())).thenReturn(json.readTree("""
				[{"name":"San Juan","canonical_name":"San Juan,Puerto Rico","target_type":"City","gps":[-66.1,18.47]}]
				"""));
		when(client.request(any())).thenReturn(json.readTree(
				"""
						{"local_results":[
						  {"title":"First","type":"Restaurant","address":"Main Street","website":"https://example.org",
						   "rating":4.5,"reviews":142,"gps_coordinates":{"latitude":18.47,"longitude":-66.1}},
						  {"title":"First","address":"Main Street","website":"https://example.org","rating":4.5,"reviews":142},
						  {"title":"Closed","temporarily_closed":true,"website":"https://example.org/closed","rating":4.5,"reviews":142},
						  {"title":"Far","website":"https://example.org/far","rating":4.5,"reviews":142,"gps_coordinates":{"latitude":30,"longitude":-66}},
						  {"title":"Unlocated","place_id":"valid_place","rating":4.5,"reviews":142},
						  {"title":"No source","website":"https://serpapi.com/search","rating":4.5,"reviews":142}],
						 "serpapi_pagination":{"next_page_token":"next"}}
						"""));
		var result = provider.search(destination);
		verify(client).request(eq(Map.of("engine", "google_maps", "type", "search", "q",
				"restaurants San Juan, Puerto Rico", "ll", "@18.47,-66.1,14z")));
		assertThat(result.items()).extracting(VacationPlanModels.RestaurantOption::name).containsExactly("First",
				"Unlocated");
		assertThat(result.items().getFirst().address()).isEqualTo("Main Street");
		assertThat(result.items().getFirst().rating()).isEqualTo(4.5);
		assertThat(result.items().get(1).sourceUrl()).contains("query_place_id=valid_place");
		assertThat(result.warnings()).anyMatch(w -> w.contains("outside") && w.contains("30.0"));
		assertThat(result.warnings()).anyMatch(w -> w.contains("unknown distance"));
		assertThat(result.warnings()).anyMatch(w -> w.contains("first page"));
		assertThat(result.warnings()).anyMatch(w -> w.contains("dietary"));
		verify(client, times(1)).request(any());
	}

	@Test
	void reportsSearchFailuresWithoutInventingRestaurants() throws Exception {
		when(client.locations(any())).thenThrow(new TravelSearchException("unavailable"));
		when(client.request(any())).thenThrow(new TravelSearchException("unavailable"));
		var result = provider.search(destination);
		assertThat(result.items()).isEmpty();
		assertThat(result.warnings()).anyMatch(w -> w.contains("restaurant search failed"));
	}

	@Test
	void realProviderResultsReachTheSerializedDailyPlan() throws Exception {
		properties.getProviders().setMode("hybrid");
		when(client.locations(any())).thenReturn(json.readTree("""
				[{"name":"San Juan","canonical_name":"San Juan,Puerto Rico","target_type":"City","gps":[-66.1,18.47]}]
				"""));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> params = invocation.getArgument(0);
			return json.readTree(params.get("q").startsWith("restaurants")
					? """
							{"local_results":[{"title":"Cafe","website":"https://example.org/cafe","address":"Main St","rating":4.5,"reviews":142},
							{"title":"Bistro","website":"https://example.org/bistro","rating":4.6,"reviews":180}]}
							"""
					: """
							{"local_results":[{"title":"Museum","website":"https://example.org/museum","rating":4.5,"reviews":142}]}
							""");
		});
		var research = new WebTravelResearch(client, new SerpApiMapsAttractions(client, properties), provider);
		var planner = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(),
				new StubFlightsProvider(), new StubHotelsProvider(), new StubAttractionsProvider(),
				new ItineraryBuilder(properties), new BudgetCalculator(properties), research);
		var start = LocalDate.now().plusDays(10);
		var request = new VacationPlanModels.TripRequest(null, "San Juan, Puerto Rico", start, start.plusDays(1), 1,
				"solo", 0, 0, "USD", List.of(), List.of(), 1, 0, List.of(), false, false, true);
		var plan = planner.planTrip(new UserInput("San Juan"), planner.validateTripRequest(request), null);
		var payload = json.findAndRegisterModules().valueToTree(plan);
		assertThat(payload.path("dailyPlans").get(0).path("lunch").path("name").asText()).isEqualTo("Cafe");
		assertThat(payload.path("dailyPlans").get(0).path("dinner").path("name").asText()).isEqualTo("Bistro");
		assertThat(payload.path("dailyPlans").get(1).path("lunch").isNull()).isTrue();
		assertThat(payload.path("attractions").get(0).path("name").asText()).isEqualTo("Museum");
		verify(client, times(2)).request(any());
	}
}

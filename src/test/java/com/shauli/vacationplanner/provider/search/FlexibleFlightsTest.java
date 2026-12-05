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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shauli.vacationplanner.model.VacationPlanModels;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class FlexibleFlightsTest {
	private final ObjectMapper json = new ObjectMapper();
	private final SerpApiSearchClient client = mock(SerpApiSearchClient.class);
	private final SerpApiFlightsProvider provider = new SerpApiFlightsProvider(client);
	private final VacationPlanModels.DestinationOption destination = new VacationPlanModels.DestinationOption("Paris",
			"France", "", 0);

	@Test
	void searchesEveryValidPairAndIncludesNycAirportsAndDates() throws Exception {
		var start = LocalDate.now().plusDays(10);
		var seen = Collections.synchronizedList(new ArrayList<Map<String, String>>());
		when(client.flightAutocomplete("Paris"))
				.thenReturn(json.readTree("{\"suggestions\":[{\"id\":\"CDG\",\"name\":\"Paris\"}]}"));
		when(client.flightAutocomplete("New York")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"city","name":"New York","id":"/m/02_286",
				"airports":[{"id":"JFK"},{"id":"LGA"},{"id":"EWR"}]}]}
				"""));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> params = invocation.getArgument(0);
			seen.add(params);
			int price = LocalDate.parse(params.get("outbound_date")).getDayOfMonth();
			return json.readTree("""
					{"best_flights":[{"price":%d,"flights":[{"airline":"A",
					"departure_airport":{"id":"JFK"},"arrival_airport":{"id":"CDG"}}]}]}
					""".formatted(price));
		});
		var result = provider.searchFlights(
				request("New York City, New York, United States", start, start.plusDays(3), 1, 1, 1, 0), destination,
				10);
		assertThat(seen).hasSize(6).allSatisfy(params -> {
			assertThat(params.get("departure_id")).isEqualTo("JFK,LGA,EWR");
			assertThat(params.get("arrival_id")).isEqualTo("CDG");
		});
		assertThat(seen.stream().map(p -> p.get("outbound_date") + "/" + p.get("return_date")).distinct()).hasSize(6);
		assertThat(result.items()).hasSize(6).allSatisfy(option -> {
			assertThat(option.outboundDate()).isBetween(start.minusDays(1), start.plusDays(1));
			assertThat(option.returnDate()).isBetween(start.plusDays(2), start.plusDays(3));
		});
		assertThat(result.warnings()).anyMatch(w -> w.contains("6 valid flight date combinations"));
		verify(client).flightAutocomplete("New York");
		verify(client, never()).flightAutocomplete("New York City, New York, United States");
	}

	@Test
	void skipsPastAndInvalidPairsAndReportsPartialFailure() throws Exception {
		var today = LocalDate.now();
		when(client.flightAutocomplete(anyString()))
				.thenReturn(json.readTree("{\"suggestions\":[{\"id\":\"CDG\",\"name\":\"Paris\"}]}"));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> params = invocation.getArgument(0);
			if (params.get("outbound_date").equals(today.plusDays(1).toString())) {
				throw new TravelSearchException("Provider unavailable.");
			}
			return json.readTree("""
					{"best_flights":[{"price":100,"flights":[{"airline":"A",
					"departure_airport":{"id":"JFK"},"arrival_airport":{"id":"CDG"}}]}]}
					""");
		});
		var result = provider.searchFlights(request("NYC", today, today.plusDays(1), 1, 1, 1, 1), destination, 10);
		verify(client, times(3)).request(any());
		assertThat(result.items()).hasSize(2);
		assertThat(result.warnings()).anyMatch(w -> w.contains("1 of 3") && w.contains(today.plusDays(1).toString()));
	}

	@Test
	void rejectsOutOfRangeFlexibilityAndReportsTotalFailure() throws Exception {
		var start = LocalDate.now().plusDays(2);
		assertThatThrownBy(
				() -> provider.searchFlights(request("NYC", start, start.plusDays(2), 3, 0, 0, 0), destination, 3))
				.isInstanceOf(TravelSearchException.class).hasMessageContaining("between 0 and 2");
		when(client.flightAutocomplete("Paris"))
				.thenReturn(json.readTree("{\"suggestions\":[{\"id\":\"CDG\",\"name\":\"Paris\"}]}"));
		when(client.flightAutocomplete("NYC"))
				.thenReturn(json.readTree("{\"suggestions\":[{\"id\":\"JFK\",\"name\":\"New York\"}]}"));
		when(client.request(any())).thenThrow(new TravelSearchException("Provider unavailable."));
		assertThatThrownBy(
				() -> provider.searchFlights(request("NYC", start, start.plusDays(2), 0, 0, 0, 0), destination, 3))
				.isInstanceOf(TravelSearchException.class).hasMessageContaining("All 1")
				.hasMessageContaining("Provider unavailable");
	}

	@Test
	void specificAirportDoesNotExpandToNycArea() throws Exception {
		var start = LocalDate.now().plusDays(2);
		when(client.flightAutocomplete("JFK"))
				.thenReturn(json.readTree("{\"suggestions\":[{\"id\":\"JFK\",\"name\":\"Kennedy\"}]}"));
		when(client.flightAutocomplete("Paris"))
				.thenReturn(json.readTree("{\"suggestions\":[{\"id\":\"CDG\",\"name\":\"Paris\"}]}"));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> params = invocation.getArgument(0);
			assertThat(params.get("departure_id")).isEqualTo("JFK");
			return json.readTree("{}");
		});
		provider.searchFlights(request("JFK", start, start.plusDays(2), 0, 0, 0, 0), destination, 3);
		verify(client).request(any());
	}

	@Test
	void searchesAllTwentyFiveCombinationsAtMaximumFlexibility() throws Exception {
		var start = LocalDate.now().plusDays(10);
		var pairs = Collections.synchronizedList(new ArrayList<String>());
		when(client.flightAutocomplete("Paris"))
				.thenReturn(json.readTree("{\"suggestions\":[{\"id\":\"CDG\",\"name\":\"Paris\"}]}"));
		when(client.flightAutocomplete("NYC"))
				.thenReturn(json.readTree("{\"suggestions\":[{\"id\":\"JFK\",\"name\":\"New York\"}]}"));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> params = invocation.getArgument(0);
			pairs.add(params.get("outbound_date") + "/" + params.get("return_date"));
			return json.readTree("{}");
		});
		var result = provider.searchFlights(request("NYC", start, start.plusDays(10), 2, 2, 2, 2), destination, 3);
		assertThat(pairs).hasSize(25).doesNotHaveDuplicates();
		assertThat(result.warnings()).anyMatch(w -> w.contains("25 valid flight date combinations"));
	}

	private static VacationPlanModels.TripRequest request(String origin, LocalDate start, LocalDate end,
			int beforeDeparture, int afterDeparture, int beforeReturn, int afterReturn) {
		return new VacationPlanModels.TripRequest(origin, "Paris", start, end, 1, "solo", 0, 0, "USD", List.of(),
				List.of(), 1, 0, List.of(), true, false, false, beforeDeparture, afterDeparture, beforeReturn,
				afterReturn);
	}
}

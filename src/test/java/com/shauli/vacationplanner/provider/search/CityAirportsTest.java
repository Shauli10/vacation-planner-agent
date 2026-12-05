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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shauli.vacationplanner.model.VacationPlanModels;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CityAirportsTest {
	private final ObjectMapper json = new ObjectMapper();
	private final SerpApiSearchClient client = mock(SerpApiSearchClient.class);
	private final SerpApiFlightsProvider provider = new SerpApiFlightsProvider(client);

	@Test
	void citySearchUsesAllProviderAirportsForBothEndsAndPrefersCityOverAirport() throws Exception {
		when(client.flightAutocomplete("Los Angeles")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"airport","name":"Los Angeles International Airport","id":"LAX"},
				{"type":"city","name":"Los Angeles","id":"/m/030qb3","description":"City in California",
				"airports":[{"id":"LAX"},{"id":"BUR"},{"id":"LGB"},{"id":"SNA"},{"id":"ONT"},{"id":"LAX"}]}]}
				"""));
		when(client.flightAutocomplete("London")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"city","name":"London","id":"/m/04jpl",
				"airports":[{"id":"LHR"},{"id":"LGW"}]}]}
				"""));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> parameters = invocation.getArgument(0);
			assertThat(parameters.get("departure_id")).isEqualTo("LAX,BUR,LGB,SNA,ONT");
			assertThat(parameters.get("arrival_id")).isEqualTo("LHR,LGW");
			return json.readTree("{}");
		});
		var result = provider.searchFlights(request("Los Angeles, California, United States", "London"),
				destination("London"), 3);
		assertThat(result.warnings()).anyMatch(w -> w.contains("LAX,BUR,LGB,SNA,ONT") && w.contains("LHR,LGW"));
		verify(client, times(1)).request(any());
		verify(client, never()).flightAutocomplete("Los Angeles, California, United States");
	}

	@Test
	void cityWithMissingOrInvalidAirportListUsesCityIdentifierAndReportsIt() throws Exception {
		when(client.flightAutocomplete("Los Angeles")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"city","name":"Los Angeles","id":"/m/030qb3",
				"airports":[{"id":"LAX"},{"id":"bad"}]}]}
				"""));
		when(client.flightAutocomplete("London")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"city","name":"London","id":"/m/04jpl"}]}
				"""));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> parameters = invocation.getArgument(0);
			assertThat(parameters.get("departure_id")).isEqualTo("/m/030qb3");
			assertThat(parameters.get("arrival_id")).isEqualTo("/m/04jpl");
			return json.readTree("{}");
		});
		var result = provider.searchFlights(request("Los Angeles", "London"), destination("London"), 3);
		assertThat(result.warnings()).anyMatch(w -> w.contains("complete airport list unavailable"));
	}

	@Test
	void usesCityNameFirstAndPicksMatchingRegion() throws Exception {
		when(client.flightAutocomplete("Paris")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"city","name":"Paris","description":"City in France","id":"/m/fr",
				"airports":[{"id":"CDG"}]},{"type":"city","name":"Paris","description":"City in Texas",
				"id":"/m/tx","airports":[{"id":"PRX"}]}]}
				"""));
		when(client.flightAutocomplete("LAX")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"airport","name":"Los Angeles International Airport","id":"LAX"}]}
				"""));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> params = invocation.getArgument(0);
			assertThat(params.get("departure_id")).isEqualTo("PRX");
			assertThat(params.get("arrival_id")).isEqualTo("LAX");
			return json.readTree("{}");
		});
		provider.searchFlights(request("Paris, Texas, United States", "LAX"), destination("LAX"), 3);
		verify(client).flightAutocomplete("Paris");
		verify(client, never()).flightAutocomplete("Paris, Texas, United States");
	}

	@Test
	void retriesFullInputOnlyWhenShortenedQueryHasNoResults() throws Exception {
		when(client.flightAutocomplete("Example")).thenReturn(json.readTree("{\"suggestions\":[]}"));
		when(client.flightAutocomplete("Example, Region")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"airport","name":"Example Airport","id":"EXA"}]}
				"""));
		when(client.flightAutocomplete("LAX")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"airport","name":"LAX","id":"LAX"}]}
				"""));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> params = invocation.getArgument(0);
			assertThat(params.get("departure_id")).isEqualTo("EXA");
			return json.readTree("{}");
		});
		provider.searchFlights(request("Example, Region", "LAX"), destination("LAX"), 3);
		var order = inOrder(client);
		order.verify(client).flightAutocomplete("Example");
		order.verify(client).flightAutocomplete("Example, Region");
	}

	@Test
	void doesNotRetryOtherProviderFailures() throws Exception {
		when(client.flightAutocomplete("Example")).thenThrow(new TravelSearchException("Provider unavailable."));
		when(client.flightAutocomplete("LAX")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"airport","name":"LAX","id":"LAX"}]}
				"""));
		assertThatThrownBy(() -> provider.searchFlights(request("Example, Region", "LAX"), destination("LAX"), 3))
				.isInstanceOf(TravelSearchException.class).hasMessage("Provider unavailable.");
		verify(client, never()).flightAutocomplete("Example, Region");
	}

	@Test
	void normalizesWhitespaceAndKeepsExplicitAirportCodesSpecific() throws Exception {
		when(client.flightAutocomplete("New York")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"city","name":"New York","id":"/m/02_286",
				"airports":[{"id":"JFK"},{"id":"LGA"},{"id":"EWR"}]}]}
				"""));
		when(client.flightAutocomplete("LAX")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"city","name":"Los Angeles","id":"/m/030qb3",
				"airports":[{"id":"LAX"},{"id":"BUR"}]},
				{"type":"airport","name":"Los Angeles International Airport","id":"LAX"}]}
				"""));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> params = invocation.getArgument(0);
			assertThat(params.get("departure_id")).isEqualTo("JFK,LGA,EWR");
			assertThat(params.get("arrival_id")).isEqualTo("LAX");
			return json.readTree("{}");
		});
		provider.searchFlights(request("  New   York City,  New York, United States  ", "LAX"), destination("LAX"), 3);
		verify(client).flightAutocomplete("New York");
		verify(client, never()).flightAutocomplete("New York City");
	}

	@Test
	void newYorkIncludesPreviousThreeAirportsIfProviderOmitsOne() throws Exception {
		when(client.flightAutocomplete("NYC")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"airport","name":"Kennedy","id":"JFK"},
				{"type":"city","name":"New York","id":"/m/02_286",
				"airports":[{"id":"JFK"},{"id":"LGA"}]}]}
				"""));
		when(client.flightAutocomplete("LAX")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"airport","name":"LAX","id":"LAX"}]}
				"""));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> params = invocation.getArgument(0);
			assertThat(params.get("departure_id")).isEqualTo("JFK,LGA,EWR");
			return json.readTree("{}");
		});
		provider.searchFlights(request("NYC", "LAX"), destination("LAX"), 3);
	}

	@Test
	void newYorkWithoutAirportListStillIncludesThreeMainAirports() throws Exception {
		when(client.flightAutocomplete("NYC")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"city","name":"New York","id":"/m/02_286"}]}
				"""));
		when(client.flightAutocomplete("LAX")).thenReturn(json.readTree("""
				{"suggestions":[{"type":"airport","name":"LAX","id":"LAX"}]}
				"""));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> params = invocation.getArgument(0);
			assertThat(params.get("departure_id")).isEqualTo("/m/02_286,JFK,LGA,EWR");
			return json.readTree("{}");
		});
		var result = provider.searchFlights(request("NYC", "LAX"), destination("LAX"), 3);
		assertThat(result.warnings()).anyMatch(w -> w.contains("complete airport list unavailable"));
	}

	private static VacationPlanModels.TripRequest request(String origin, String destination) {
		var date = LocalDate.now().plusDays(20);
		return new VacationPlanModels.TripRequest(origin, destination, date, date.plusDays(5), 1, "solo", 0, 0, "USD",
				List.of(), List.of(), 1, 0, List.of());
	}

	private static VacationPlanModels.DestinationOption destination(String name) {
		return new VacationPlanModels.DestinationOption(name, null, "", 0);
	}
}

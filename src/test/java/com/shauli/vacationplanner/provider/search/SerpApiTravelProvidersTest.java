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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.support.BudgetCalculator;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SerpApiTravelProvidersTest {
	private final RestClient.Builder builder = RestClient.builder().baseUrl("https://serpapi.com");
	private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
	private final SerpApiSearchClient client = new SerpApiSearchClient(builder.build(), "test-placeholder");
	private final VacationPlanModels.DestinationOption destination = new VacationPlanModels.DestinationOption(
			"San Juan", "Puerto Rico", "Warm", 0);

	private static org.springframework.test.web.client.RequestMatcher queryParamDoesNotExist(String name) {
		return request -> assertThat(org.springframework.web.util.UriComponentsBuilder.fromUri(request.getURI()).build()
				.getQueryParams().containsKey(name)).isFalse();
	}

	@Test
	void searchesResolvedAirportsAndPreservesRoundTripPriceWithoutInventingReturnOrLink() {
		server.expect(queryParam("engine", "google_flights_autocomplete")).andExpect(queryParam("q", "Newark"))
				.andRespond(json("{\"suggestions\":[{\"name\":\"Newark Airport\",\"id\":\"EWR\"}]}"));
		server.expect(queryParam("engine", "google_flights_autocomplete")).andExpect(queryParam("q", "San%20Juan"))
				.andRespond(json("{\"suggestions\":[{\"name\":\"San Juan\",\"id\":\"/m/0rj6m\"}]}"));
		server.expect(queryParam("engine", "google_flights")).andExpect(queryParam("departure_id", "EWR"))
				.andExpect(queryParam("adults", "2")).andExpect(queryParam("children", "2"))
				.andExpect(queryParam("outbound_date", "2026-12-22")).andExpect(queryParam("return_date", "2026-12-30"))
				.andExpect(queryParam("currency", "USD")).andExpect(queryParam("stops", "1")).andRespond(json("""
						{"best_flights":[{"price":1200,"flights":[{"airline":"United",
						"departure_airport":{"id":"EWR","time":"2026-12-22 08:00"},
						"arrival_airport":{"id":"SJU","time":"2026-12-22 13:00"}}]}]}
						"""));
		var result = new SerpApiFlightsProvider(client).searchFlights(request(), destination, 2);
		assertThat(result.items()).singleElement().satisfies(flight -> {
			assertThat(flight.price()).isEqualTo(1200);
			assertThat(flight.departure()).isEqualTo("EWR 2026-12-22 08:00");
			assertThat(flight.arrival()).isEqualTo("SJU 2026-12-22 13:00");
			assertThat(flight.bookingUrl()).isNull();
			assertThat(flight.observedAt()).isNotNull();
		});
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("return flight"));
		server.verify();
	}

	@Test
	void sendsCityAirportListsInOneFlightRequest() {
		server.expect(queryParam("engine", "google_flights_autocomplete")).andExpect(queryParam("q", "Los%20Angeles"))
				.andRespond(json("""
						{"suggestions":[{"type":"city","name":"Los Angeles","id":"/m/030qb3",
						"airports":[{"id":"LAX"},{"id":"BUR"},{"id":"LGB"}]}]}
						"""));
		server.expect(queryParam("engine", "google_flights_autocomplete")).andExpect(queryParam("q", "San%20Juan"))
				.andRespond(json("""
						{"suggestions":[{"type":"city","name":"San Juan","id":"/m/0rj6m",
						"airports":[{"id":"SJU"},{"id":"SIG"}]}]}
						"""));
		server.expect(queryParam("engine", "google_flights")).andExpect(queryParam("departure_id", "LAX,BUR,LGB"))
				.andExpect(queryParam("arrival_id", "SJU,SIG")).andRespond(json("{}"));
		var start = LocalDate.now().plusDays(30);
		var trip = new VacationPlanModels.TripRequest("Los Angeles", "San Juan", start, start.plusDays(5), 1, "solo", 0,
				0, "USD", List.of(), List.of(), 1, 0, List.of());
		var result = new SerpApiFlightsProvider(client).searchFlights(trip, destination, 2);
		assertThat(result.warnings()).anyMatch(w -> w.contains("LAX,BUR,LGB") && w.contains("SJU,SIG"));
		server.verify();
	}

	@Test
	void canonicalizesNewYorkCityBeforeAutocomplete() {
		server.expect(queryParam("engine", "google_flights_autocomplete")).andExpect(queryParam("q", "New%20York"))
				.andRespond(json("""
						{"suggestions":[{"type":"city","name":"New York","id":"/m/02_286",
						"airports":[{"id":"JFK"},{"id":"LGA"},{"id":"EWR"}]}]}
						"""));
		server.expect(queryParam("engine", "google_flights_autocomplete")).andExpect(queryParam("q", "San%20Juan"))
				.andRespond(json("{\"suggestions\":[{\"name\":\"San Juan\",\"id\":\"/m/0rj6m\"}]}"));
		server.expect(queryParam("engine", "google_flights")).andExpect(queryParam("departure_id", "JFK,LGA,EWR"))
				.andRespond(json("""
						{"best_flights":[{"price":100,"flights":[{"airline":"United",
						"departure_airport":{"id":"EWR"},"arrival_airport":{"id":"SJU"}}]}]}
						"""));
		var start = LocalDate.now().plusDays(30);
		var trip = new VacationPlanModels.TripRequest("New York City, New York, United States", "San Juan", start,
				start.plusDays(5), 1, "solo", 0, 0, "USD", List.of(), List.of(), 1, 0, List.of());
		var result = new SerpApiFlightsProvider(client).searchFlights(trip, destination, 2);
		assertThat(result.items()).singleElement()
				.satisfies(flight -> assertThat(flight.departure()).startsWith("EWR"));
		server.verify();
	}

	@Test
	void retriesFullLocationWhenShortAutocompleteQueryReturnsNoResults() {
		server.expect(queryParam("engine", "google_flights_autocomplete")).andExpect(queryParam("q", "Example"))
				.andRespond(json(
						"{\"error\":\"Google Flights Autocomplete hasn't returned any results for this query.\"}"));
		server.expect(queryParam("engine", "google_flights_autocomplete"))
				.andExpect(queryParam("q", "Example,%20Region")).andRespond(
						json("{\"suggestions\":[{\"type\":\"airport\",\"name\":\"Example Airport\",\"id\":\"EXA\"}]}"));
		server.expect(queryParam("engine", "google_flights_autocomplete")).andExpect(queryParam("q", "San%20Juan"))
				.andRespond(json("{\"suggestions\":[{\"name\":\"San Juan\",\"id\":\"/m/0rj6m\"}]}"));
		server.expect(queryParam("engine", "google_flights")).andExpect(queryParam("departure_id", "EXA"))
				.andRespond(json("{}"));
		var start = LocalDate.now().plusDays(30);
		var trip = new VacationPlanModels.TripRequest("Example, Region", "San Juan", start, start.plusDays(5), 1,
				"solo", 0, 0, "USD", List.of(), List.of(), 1, 0, List.of());
		new SerpApiFlightsProvider(client).searchFlights(trip, destination, 2);
		server.verify();
	}

	@Test
	void searchesHotelsAndRentalsWithGuestAgesAndKeepsTotalStayPrice() {
		expectDestination();
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andExpect(queryParam("children", "2")).andExpect(queryParam("children_ages", "12,14"))
				.andExpect(queryParam("check_in_date", "2026-12-22"))
				.andExpect(queryParam("check_out_date", "2026-12-30")).andRespond(json("""
						{"properties":[{"name":"Hotel One","link":"https://example.org/hotel",
						"rate_per_night":{"extracted_lowest":120},"total_rate":{"extracted_lowest":1000},
						"overall_rating":4.3,"reviews":100}]}
						"""));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(
				json("""
						{"properties":[						{"name":"Rental One","link":"https://example.org/rental","overall_rating":4.4,"reviews":120,
						"rate_per_night":{"extracted_lowest":150},
						"total_rate":{"extracted_lowest":1300}}]}
						"""));
		var result = hotelProvider().searchHotels(request(), destination, 2);
		assertThat(result.items()).hasSize(2);
		assertThat(result.items().get(0).propertyType()).isEqualTo("hotel");
		assertThat(result.items().get(0).totalStayPrice()).isEqualTo(1000);
		assertThat(result.items().get(0).sourceUrl()).isEqualTo("https://example.org/hotel");
		assertThat(result.items().get(0).locationSummary()).isEqualTo("Location unverified");
		assertThat(result.items().get(0).bookingUrl()).isNull();
		assertThat(result.items().get(1).propertyType()).isEqualTo("vacation rental");
		var budget = new BudgetCalculator(new VacationPlannerProperties()).calculate(request(),
				new VacationPlanModels.FlightOptions(List.of(new VacationPlanModels.FlightOption("Airline", 1200, "USD",
						"EWR", "SJU", 0, null, "unverified", null))),
				result, new VacationPlanModels.DailyItinerary(List.of()));
		assertThat(budget.flights()).isZero();
		assertThat(result.items()).allMatch(VacationPlanModels.HotelOption::locationUnverified);
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("excluded from the budget"));
		assertThat(budget.lodging()).isZero();
		server.verify();
	}

	@Test
	void showsAllReturnedResultsAndNeverAssumesRequestedLocation() {
		expectDestination();
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andRespond(
						json("""
								{"properties":[{"name":"Hotel 1","link":"https://example.org/1","overall_rating":4.5,"reviews":120},{"name":"Hotel 2","link":"https://example.org/2","overall_rating":4.5,"reviews":120},{"name":"Hotel 3","link":"https://example.org/3","overall_rating":4.5,"reviews":120},
								{"name":"Hotel 4","link":"https://example.org/4","overall_rating":4.5,"reviews":120},{"name":"Hotel 5","link":"https://example.org/5","overall_rating":4.5,"reviews":120}],
								"serpapi_pagination":{"next_page_token":"next"}}
								"""));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(
				json("""
						{"properties":[{"name":"Rochester rental","address":"Rochester, New York","link":"https://example.org/r1","overall_rating":4.5,"reviews":120},
						{"name":"Rental 2","link":"https://example.org/r2","overall_rating":4.5,"reviews":120},{"name":"Rental 3","link":"https://example.org/r3","overall_rating":4.5,"reviews":120},{"name":"Rental 4","link":"https://example.org/r4","overall_rating":4.5,"reviews":120}]}
						"""));
		var result = hotelProvider().searchHotels(request(), destination,
				new VacationPlannerProperties().getMaxHotelOptions());
		assertThat(result.items()).hasSize(9);
		assertThat(result.items().get(5).locationSummary()).isEqualTo("Rochester, New York (location unverified)");
		assertThat(result.items().get(6).locationSummary()).isEqualTo("Location unverified");
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("outside the requested destination"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("first page"));
		server.verify();
	}

	@Test
	void excludesUnverifiedStaysButKeepsSampleStaysInBudget() {
		var stays = new VacationPlanModels.HotelOptions(List.of(
				new VacationPlanModels.HotelOption("Unverified", 1, "USD", 0, "Location unverified", null, "hotel", 8.0,
						null, null, true),
				new VacationPlanModels.HotelOption("Sample", 100, "USD", 0, "Sample location", null)));
		var budget = new BudgetCalculator(new VacationPlannerProperties()).calculate(request(),
				new VacationPlanModels.FlightOptions(List.of()), stays,
				new VacationPlanModels.DailyItinerary(List.of()));
		assertThat(budget.lodging()).isEqualTo(800);
	}

	@Test
	void reportsWhenConfiguredLimitTruncatesResults() {
		expectDestination();
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andRespond(json(
						"{\"properties\":[{\"name\":\"Hotel 1\",\"link\":\"https://example.org/1\",\"overall_rating\":4.5,\"reviews\":120},{\"name\":\"Hotel 2\",\"link\":\"https://example.org/2\",\"overall_rating\":4.5,\"reviews\":120}]}"));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(json(
				"{\"properties\":[{\"name\":\"Rental 1\",\"link\":\"https://example.org/r1\",\"overall_rating\":4.5,\"reviews\":120}]}"));
		var result = hotelProvider().searchHotels(request(), destination, 1);
		assertThat(result.items()).hasSize(2);
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("1 more returned results"));
		server.verify();
	}

	@Test
	void preservesHotelsWhenRentalSearchFails() {
		expectDestination();
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andRespond(json(
						"{\"properties\":[{\"name\":\"Hotel One\",\"link\":\"https://example.org/1\",\"overall_rating\":4.5,\"reviews\":120}]}"));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
		var result = hotelProvider().searchHotels(request(), destination, 2);
		assertThat(result.items()).hasSize(1);
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("vacation rental search failed"));
		server.verify();
	}

	@Test
	void excludesMissingAndInvalidSourcesBeforeApplyingLimit() {
		expectDestination();
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andRespond(
						json("""
								{"properties":[{"name":"Missing","overall_rating":4.5,"reviews":120},{"name":"Empty","link":"","overall_rating":4.5,"reviews":120},
								{"name":"Relative","link":"/hotel","overall_rating":4.5,"reviews":120},{"name":"Unsafe","link":"javascript:alert(1)","overall_rating":4.5,"reviews":120},
								{"name":"Credentials","link":"https://user:pass@example.org/hotel","overall_rating":4.5,"reviews":120},
								{"name":"Valid","link":"https://example.org/hotel","overall_rating":4.5,"reviews":120},
								{"name":"Over limit","link":"http://example.org/other","overall_rating":4.5,"reviews":120}]}
								"""));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(
				json("""
						{"properties":[{"name":"No source","overall_rating":4.5,"reviews":120},{"name":"Rental","link":"https://example.org/rental","overall_rating":4.5,"reviews":120}]}
						"""));
		var result = hotelProvider().searchHotels(request(), destination, 1);
		assertThat(result.items()).extracting(VacationPlanModels.HotelOption::name).containsExactly("Valid", "Rental");
		assertThat(result.items()).allSatisfy(h -> assertThat(h.sourceUrl()).startsWith("https://"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Excluded 5 hotel", "property source"));
		assertThat(result.warnings())
				.anySatisfy(w -> assertThat(w).contains("Excluded 1 vacation rental", "property source"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("1 more returned results"));
		server.verify();
	}

	@Test
	void reportsWhenNoResultsHaveValidSources() {
		expectDestination();
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andRespond(json("{\"properties\":[{\"name\":\"No source\",\"overall_rating\":4.5,\"reviews\":120}]}"));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(json(
				"{\"properties\":[{\"name\":\"Bad source\",\"link\":\"ftp://example.org/\",\"overall_rating\":4.5,\"reviews\":120}]}"));
		var result = hotelProvider().searchHotels(request(), destination, 10);
		assertThat(result.items()).isEmpty();
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("No hotel results available"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("No vacation rental results available"));
		server.verify();
	}

	@Test
	void refusesToGuessChildAgesOrCounts() {
		var unknown = new VacationPlanModels.TripRequest("Newark", null, LocalDate.of(2026, 12, 22),
				LocalDate.of(2026, 12, 30), 4, "family", 0, 0, "USD", List.of(), List.of(), 2, 2, List.of(12));
		assertThatThrownBy(() -> hotelProvider().searchHotels(unknown, destination, 2))
				.isInstanceOf(TravelSearchException.class).hasMessageContaining("age");
		assertThatThrownBy(() -> new SerpApiFlightsProvider(client).searchFlights(unknown, destination, 2))
				.isInstanceOf(TravelSearchException.class).hasMessageContaining("age");
	}

	@Test
	void refusesToGuessInfantSeating() {
		var infant = new VacationPlanModels.TripRequest("Newark", null, LocalDate.of(2026, 12, 22),
				LocalDate.of(2026, 12, 30), 2, "family", 0, 0, "USD", List.of(), List.of(), 1, 1, List.of(1));
		assertThatThrownBy(() -> new SerpApiFlightsProvider(client).searchFlights(infant, destination, 2))
				.isInstanceOf(TravelSearchException.class).hasMessageContaining("seat or lap");
	}

	@Test
	void missingGuestBreakdownReturnsHelpfulPlanWarning() {
		var incomplete = new VacationPlanModels.TripRequest("Newark", null, LocalDate.of(2026, 12, 22),
				LocalDate.of(2026, 12, 30), 4, "family", 0, 0, "USD", List.of(), List.of());
		assertThatThrownBy(() -> new SerpApiFlightsProvider(client).searchFlights(incomplete, destination, 2))
				.isInstanceOf(TravelSearchException.class).hasMessageContaining("adults and children");
	}

	private static VacationPlanModels.TripRequest request() {
		return new VacationPlanModels.TripRequest("Newark", "San Juan", LocalDate.of(2026, 12, 22),
				LocalDate.of(2026, 12, 30), 4, "family", 8000, 10000, "USD", List.of("warm"),
				List.of("direct flights only"), 2, 2, List.of(12, 14));
	}

	@Test
	void filtersByConfiguredDistanceBeforeApplyingLimitAndRetainsUnknownLocations() {
		expectDestination();
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andRespond(
						json("""
								{"properties":[
								  {"name":"Bucks County","link":"https://example.org/1","overall_rating":4.5,"reviews":120,"gps_coordinates":{"latitude":40.3,"longitude":-75.1}},
								  {"name":"Near","link":"https://example.org/2","overall_rating":4.5,"reviews":120,"gps_coordinates":{"latitude":18.47,"longitude":-66.1}},
								  {"name":"Unknown","link":"https://example.org/3","overall_rating":4.5,"reviews":120,"gps_coordinates":{"latitude":999,"longitude":0}},
								  {"name":"Other near","link":"https://example.org/4","overall_rating":4.5,"reviews":120,"gps_coordinates":{"latitude":18.47,"longitude":-66.1}}]}
								"""));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(
				json("""
						{"properties":[{"name":"Far rental","link":"https://example.org/5","overall_rating":4.5,"reviews":120,"gps_coordinates":{"latitude":40.3,"longitude":-75.1}},
						{"name":"Unknown rental","link":"https://example.org/6","overall_rating":4.5,"reviews":120}]}
						"""));
		var properties = new VacationPlannerProperties();
		properties.setStaySearchRadiusKm(10);
		var result = new SerpApiHotelsProvider(client, properties).searchHotels(request(), destination, 2);
		assertThat(result.items()).extracting(VacationPlanModels.HotelOption::name).containsExactly("Near", "Unknown",
				"Unknown rental");
		assertThat(result.items().get(0).distanceFromDestinationKm()).isLessThan(10);
		assertThat(result.items().get(1).distanceFromDestinationKm()).isNull();
		assertThat(result.items()).allMatch(VacationPlanModels.HotelOption::locationUnverified);
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Excluded 1 hotel", "10.0 km"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Excluded 1 vacation rental"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("configured limit"));
		server.verify();
	}

	@Test
	void honorsRadiusAtKnownDistances() {
		expectDestination();
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andRespond(
						json("""
								{"properties":[{"name":"Inside","link":"https://example.org/1","overall_rating":4.5,"reviews":120,"gps_coordinates":{"latitude":18.487,"longitude":-66.1}},
								{"name":"Outside","link":"https://example.org/2","overall_rating":4.5,"reviews":120,"gps_coordinates":{"latitude":18.489,"longitude":-66.1}}]}
								"""));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(json("{\"properties\":[]}"));
		var properties = new VacationPlannerProperties();
		properties.setStaySearchRadiusKm(2);
		var result = new SerpApiHotelsProvider(client, properties).searchHotels(request(), destination, 10);
		assertThat(result.items()).extracting(VacationPlanModels.HotelOption::name).containsExactly("Inside");
		assertThat(result.items().get(0).distanceFromDestinationKm()).isBetween(1.8, 2.0);
		server.verify();
	}

	@Test
	void warnsAndLeavesDistancesUnknownWhenLocationLookupFails() {
		server.expect(queryParam("limit", "100")).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andRespond(
						json("""
								{"properties":[{"name":"Unfiltered","link":"https://example.org/1","overall_rating":4.5,"reviews":120,"gps_coordinates":{"latitude":40.3,"longitude":-75.1}}]}
								"""));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(json("{\"properties\":[]}"));
		var result = hotelProvider().searchHotels(request(), destination, 10);
		assertThat(result.items()).singleElement().satisfies(h -> assertThat(h.distanceFromDestinationKm()).isNull());
		assertThat(result.warnings())
				.anySatisfy(w -> assertThat(w).contains("lookup failed", "filtering was not applied"));
		server.verify();
	}

	@Test
	void rejectsMismatchedLocationResolutionAndInvalidRadius() {
		server.expect(queryParam("limit", "100")).andRespond(json("""
				[{"name":"San Juan","canonical_name":"San Juan,San Juan Province,Argentina",
				"target_type":"City","gps":[-68.5,-31.5]}]
				"""));
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andRespond(json("{\"properties\":[]}"));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(json("{\"properties\":[]}"));
		var result = hotelProvider().searchHotels(request(), destination, 10);
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Could not resolve"));
		assertThatThrownBy(() -> new VacationPlannerProperties().setStaySearchRadiusKm(0))
				.isInstanceOf(IllegalArgumentException.class);
		server.verify();
	}

	@Test
	void locationAndBothStayCategoriesRunConcurrently() {
		var client = mock(SerpApiSearchClient.class);
		var started = new CountDownLatch(3);
		var overlapped = new AtomicBoolean(true);
		var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
		when(client.locations(any())).thenAnswer(invocation -> {
			started.countDown();
			if (!started.await(5, TimeUnit.SECONDS)) {
				overlapped.set(false);
			}
			return mapper.createArrayNode();
		});
		when(client.request(any())).thenAnswer(invocation -> {
			started.countDown();
			if (!started.await(5, TimeUnit.SECONDS)) {
				overlapped.set(false);
			}
			return mapper.createObjectNode().set("properties", mapper.createArrayNode());
		});
		new SerpApiHotelsProvider(client, new VacationPlannerProperties()).searchHotels(request(), destination, 10);
		assertThat(started.getCount()).isZero();
		assertThat(overlapped).isTrue();
	}

	@Test
	void airportLookupsRunConcurrentlyBeforeFlightSearch() {
		var client = mock(SerpApiSearchClient.class);
		var started = new CountDownLatch(2);
		var overlapped = new AtomicBoolean(true);
		var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
		when(client.flightAutocomplete(any())).thenAnswer(invocation -> {
			started.countDown();
			if (!started.await(5, TimeUnit.SECONDS)) {
				overlapped.set(false);
			}
			return mapper.readTree("{\"suggestions\":[{\"id\":\"EWR\",\"name\":\"Airport\"}]}");
		});
		when(client.request(any())).thenAnswer(invocation -> mapper.readTree("{\"best_flights\":[]}"));
		new SerpApiFlightsProvider(client).searchFlights(request(), destination, 2);
		assertThat(started.getCount()).isZero();
		assertThat(overlapped).isTrue();
		verify(client).request(any());
	}

	@Test
	void resolvesBarcelonaCityRatherThanProvinceAndReportsAmbiguousMatches() {
		server.expect(requestTo("https://serpapi.com/locations.json?q=Barcelona&limit=100")).andRespond(json("""
				[{"name":"Barcelona","canonical_name":"Province of Barcelona,Catalonia,Spain",
				  "target_type":"Province","gps":[2.1734035,41.3850639]},
				 {"name":"Barcelona","canonical_name":"Barcelona,Catalonia,Spain",
				  "target_type":"City","gps":[2.1734035,41.3850639]},
				 {"name":"Barcelona","canonical_name":"Barcelona,Anzoategui,Venezuela",
				  "target_type":"City","gps":[-64.67768,10.1445691]}]
				"""));
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andRespond(
						json("""
								{"properties":[{"name":"Barcelona stay","link":"https://example.org/1","overall_rating":4.5,"reviews":120,"gps_coordinates":{"latitude":41.39,"longitude":2.17}},
								{"name":"Bucks County","link":"https://example.org/2","overall_rating":4.5,"reviews":120,"gps_coordinates":{"latitude":40.3,"longitude":-75.1}}]}
								"""));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(json("{\"properties\":[]}"));
		var barcelona = new VacationPlanModels.DestinationOption("Barcelona", null, "", 0);
		var result = hotelProvider().searchHotels(request(), barcelona, 10);
		assertThat(result.items()).extracting(VacationPlanModels.HotelOption::name).containsExactly("Barcelona stay");
		assertThat(result.items().get(0).distanceFromDestinationKm()).isLessThan(1);
		assertThat(result.warnings())
				.anySatisfy(w -> assertThat(w).contains("Barcelona,Catalonia,Spain", "Multiple locations matched"));
		server.verify();
	}

	@Test
	void resolvesRegionAndCountryQualifiersAgainstCanonicalLocation() {
		server.expect(queryParam("limit", "100")).andRespond(json("""
				[{"name":"Barcelona","canonical_name":"Barcelona,Anzoategui,Venezuela",
				  "target_type":"City","gps":[-64.67768,10.1445691]},
				 {"name":"Barcelona","canonical_name":"Barcelona,Catalonia,Spain",
				  "target_type":"City","gps":[2.1734035,41.3850639]}]
				"""));
		server.expect(queryParam("engine", "google_hotels")).andExpect(queryParamDoesNotExist("vacation_rentals"))
				.andRespond(
						json("""
								{"properties":[{"name":"Barcelona stay","link":"https://example.org/1","overall_rating":4.5,"reviews":120,"gps_coordinates":{"latitude":41.39,"longitude":2.17}}]}
								"""));
		server.expect(queryParam("vacation_rentals", "true")).andRespond(json("{\"properties\":[]}"));
		var barcelona = new VacationPlanModels.DestinationOption("Barcelona, Catalonia, Spain", null, "", 0);
		var result = hotelProvider().searchHotels(request(), barcelona, 10);
		assertThat(result.items()).singleElement()
				.satisfies(h -> assertThat(h.distanceFromDestinationKm()).isLessThan(1));
		assertThat(result.warnings()).noneSatisfy(w -> assertThat(w).contains("Multiple locations matched"));
		server.verify();
	}

	private void expectDestination() {
		server.expect(queryParam("limit", "100")).andExpect(queryParam("q", "San%20Juan")).andRespond(json("""
				[{"name":"San Juan","canonical_name":"San Juan,San Juan,Puerto Rico",
				"target_type":"City","gps":[-66.1,18.47]}]
				"""));
	}

	private SerpApiHotelsProvider hotelProvider() {
		return new SerpApiHotelsProvider(client, new VacationPlannerProperties());
	}

	private static org.springframework.test.web.client.ResponseCreator json(String body) {
		return withSuccess(body, MediaType.APPLICATION_JSON);
	}
}

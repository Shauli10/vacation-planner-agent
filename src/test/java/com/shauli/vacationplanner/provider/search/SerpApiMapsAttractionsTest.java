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

import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class SerpApiMapsAttractionsTest {
	private final ObjectMapper mapper = new ObjectMapper();
	private final SerpApiSearchClient client = mock(SerpApiSearchClient.class);
	private final VacationPlannerProperties properties = new VacationPlannerProperties();
	private final SerpApiMapsAttractions provider = new SerpApiMapsAttractions(client, properties);
	private final VacationPlanModels.DestinationOption destination = new VacationPlanModels.DestinationOption(
			"San Juan", "Puerto Rico", "", 0);

	@BeforeEach
	void setup() throws Exception {
		when(client.locations(any())).thenReturn(mapper.readTree("""
				[{"name":"San Juan","canonical_name":"San Juan,San Juan,Puerto Rico",
				  "target_type":"City","gps":[-66.1,18.47]}]
				"""));
	}

	@Test
	void mapsFirstPageInProviderOrderAndRejectsUnsafeOrInvalidOptionalFields() throws Exception {
		when(client.request(any())).thenReturn(mapper.readTree(
				"""
						{"local_results":[
						  {"title":"First","website":"https://example.org/1","rating":4.8,"reviews":123,"description":" A museum ","thumbnail":"https://images.example.org/photo.jpg"},
						  {"title":"Second","website":"https://example.org/2","rating":5.1,"reviews":-1,"description":"","thumbnail":"https://serpapi.com/image.jpg"},
						  {"title":"Third","website":"https://example.org/3","rating":"4.5","reviews":2.5,"thumbnail":"https://images.example.org/photo?token=secret"},
						  {"title":"Fourth","website":"https://example.org/4","rating":0,"reviews":0,"thumbnail":"http://images.example.org/a"},
						  {"title":"Fifth","website":"https://example.org/5","rating":5,"reviews":2147483648,"thumbnail":"https://images.example.org/%74oken/secret"},
						  {"title":"Sixth","website":"https://example.org/6","rating":4.5,"reviews":120,"thumbnail":"https://127.0.0.1/image"},
						  {"title":"Seventh","website":"https://example.org/7","rating":4.5,"reviews":120,"thumbnail":"https://images.example.org/photo#secret"},
						  {"title":"Eighth","website":"https://example.org/8","rating":4.5,"reviews":120,"thumbnail":"https://images.example.org/photo?key=secret"}
						],"serpapi_pagination":{"next":"https://serpapi.com/search?api_key=secret"}}
						"""));
		var result = provider.search(destination);
		assertThat(result.items()).extracting(VacationPlanModels.AttractionOption::name).containsExactly("First",
				"Sixth", "Seventh", "Eighth");
		var first = result.items().getFirst();
		assertThat(first.rating()).isEqualTo(4.8);
		assertThat(first.reviews()).isEqualTo(123);
		assertThat(first.description()).isEqualTo("A museum");
		assertThat(first.imageUrl()).isEqualTo("https://images.example.org/photo.jpg");
		assertThat(result.items().subList(1, 4)).allSatisfy(item -> assertThat(item.imageUrl()).isNull());
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Excluded 4 attraction"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("only the first page"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("availability", "travel dates"));
		verify(client).request(any());
	}

	@Test
	void warnsAboutNextPageTokenWithoutRequestingIt() throws Exception {
		when(client.request(any())).thenReturn(mapper.readTree("""
				{"local_results":[],"serpapi_pagination":{"next_page_token":"next"}}
				"""));
		assertThat(provider.search(destination).warnings()).anySatisfy(w -> assertThat(w).contains("first page"));
		verify(client).request(any());
	}

	@Test
	void filtersDistanceAndKeepsUnknownCoordinatesWithWarnings() throws Exception {
		properties.setAttractionSearchRadiusKm(2);
		when(client.request(any())).thenReturn(mapper.readTree(
				"""
						{"local_results":[
						  {"title":"Near","type":"Museum","website":"https://museum.example","rating":4.5,"reviews":120,"gps_coordinates":{"latitude":18.487,"longitude":-66.1}},
						  {"title":"Far","website":"https://far.example","rating":4.5,"reviews":120,"gps_coordinates":{"latitude":18.489,"longitude":-66.1}},
						  {"title":"Unknown","place_id":"ChIJ_valid-123","rating":4.5,"reviews":120,"gps_coordinates":{"latitude":999,"longitude":0}},
						  {"title":"No GPS","website":"https://example.org","rating":4.5,"reviews":120},
						  {"title":"Missing source","rating":4.5,"reviews":120,"gps_coordinates":{"latitude":18.47,"longitude":-66.1}},
						  {"title":"  ","website":"https://example.org","rating":4.5,"reviews":120}]}
						"""));
		var result = provider.search(destination);
		verify(client).request(eq(Map.of("engine", "google_maps", "type", "search", "q",
				"tourist attractions San Juan, Puerto Rico", "ll", "@18.47,-66.1,14z")));
		assertThat(result.items()).extracting(VacationPlanModels.AttractionOption::name).containsExactly("Near",
				"Unknown", "No GPS");
		assertThat(result.items().getFirst().category()).isEqualTo("Museum");
		assertThat(result.items()).allSatisfy(item -> {
			assertThat(item.priceEstimate()).isZero();
			assertThat(item.durationHours()).isZero();
		});
		assertThat(result.items().get(1).sourceUrl())
				.isEqualTo("https://www.google.com/maps/search/?api=1&query=Unknown&query_place_id=ChIJ_valid-123");
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Excluded 1", "2.0 km"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Unknown", "No GPS", "coordinates"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("1 attraction", "source"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("1 attraction", "title"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("unknown, not free"));
	}

	@Test
	void searchesPreferencesInOneMapsRequestWithTheSameDistanceFilter() throws Exception {
		properties.setAttractionSearchRadiusKm(2);
		when(client.request(any())).thenReturn(mapper.readTree(
				"""
						{"local_results":[
						  {"title":"Adventure park","website":"https://example.org/park","rating":4.7,"reviews":120,
						   "description":"Zip lines","thumbnail":"https://images.example.org/park.jpg",
						   "gps_coordinates":{"latitude":18.47,"longitude":-66.1}},
						  {"title":"Far","website":"https://example.org/far","rating":4.5,"reviews":120,"gps_coordinates":{"latitude":19,"longitude":-66.1}}]}
						"""));
		var result = provider.search(destination, java.util.List.of("things teenagers would enjoy"));
		verify(client).request(eq(Map.of("engine", "google_maps", "type", "search", "q",
				"things teenagers would enjoy attractions San Juan, Puerto Rico", "ll", "@18.47,-66.1,14z")));
		assertThat(result.items()).hasSize(1);
		assertThat(result.items().getFirst().imageUrl()).isEqualTo("https://images.example.org/park.jpg");
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Excluded 1", "2.0 km"));
	}

	@Test
	void includesExactBoundaryAndExcludesBeyondIt() throws Exception {
		properties.setAttractionSearchRadiusKm(DestinationLocation.distanceKm(
				new DestinationLocation.Coordinates(18.47, -66.1), new DestinationLocation.Coordinates(18.48, -66.1)));
		when(client.request(any())).thenReturn(mapper.readTree(
				"""
						{"local_results":[
						  {"title":"Boundary","website":"https://example.org/1","rating":4.5,"reviews":120,"gps_coordinates":{"latitude":18.48,"longitude":-66.1}},
						  {"title":"Beyond","website":"https://example.org/2","rating":4.5,"reviews":120,"gps_coordinates":{"latitude":18.480001,"longitude":-66.1}}]}
						"""));
		assertThat(provider.search(destination).items()).extracting(VacationPlanModels.AttractionOption::name)
				.containsExactly("Boundary");
	}

	@Test
	void unresolvedCountryDoesNotBiasOrFilter() throws Exception {
		when(client.locations("Puerto Rico")).thenReturn(mapper.readTree("""
				[{"name":"Puerto Rico","canonical_name":"Puerto Rico","target_type":"Country","gps":[-66,18]}]
				"""));
		when(client.request(any())).thenReturn(mapper.readTree(
				"""
						{"local_results":[{"title":"Far","website":"https://example.org","rating":4.5,"reviews":120,"gps_coordinates":{"latitude":40,"longitude":-75}}]}
						"""));
		var result = provider.search(new VacationPlanModels.DestinationOption("Puerto Rico", "Puerto Rico", "", 0));
		verify(client)
				.request(eq(Map.of("engine", "google_maps", "type", "search", "q", "tourist attractions Puerto Rico")));
		assertThat(result.items()).hasSize(1);
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Could not resolve", "not applied"));
	}

	@Test
	void lookupFailurePreservesUnfilteredResults() throws Exception {
		when(client.locations(any())).thenThrow(new TravelSearchException("lookup unavailable"));
		when(client.request(any())).thenReturn(mapper.readTree(
				"""
						{"local_results":[{"title":"Far","website":"https://example.org","rating":4.5,"reviews":120,"gps_coordinates":{"latitude":40,"longitude":-75}}]}
						"""));
		var result = provider.search(destination);
		assertThat(result.items()).hasSize(1);
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("lookup failed", "not applied"));
		verify(client).request(eq(
				Map.of("engine", "google_maps", "type", "search", "q", "tourist attractions San Juan, Puerto Rico")));
	}

	@Test
	void warnsAboutAmbiguousCityButRejectsNonCityAndHonorsQualifiers() throws Exception {
		when(client.locations("Barcelona")).thenReturn(mapper.readTree("""
				[{"name":"Barcelona","canonical_name":"Barcelona,Catalonia,Spain","target_type":"Province","gps":[5,5]},
				 {"name":"Barcelona","canonical_name":"Barcelona,Catalonia,Spain","target_type":"City","gps":[2,41]},
				 {"name":"Barcelona","canonical_name":"Barcelona,Other,Spain","target_type":"City","gps":[3,42]},
				 {"name":"Barcelona","canonical_name":"Barcelona,Venezuela","target_type":"City","gps":[-64,10]}]
				"""));
		when(client.request(any())).thenReturn(mapper.readTree("{\"local_results\":[]}"));
		var ambiguous = provider.search(new VacationPlanModels.DestinationOption("Barcelona", "Spain", "", 0));
		assertThat(ambiguous.warnings())
				.anySatisfy(w -> assertThat(w).contains("Barcelona,Catalonia,Spain", "Multiple locations matched"));
		verify(client).request(eq(Map.of("engine", "google_maps", "type", "search", "q",
				"tourist attractions Barcelona, Spain", "ll", "@41.0,2.0,14z")));
		var qualified = provider
				.search(new VacationPlanModels.DestinationOption("Barcelona, Catalonia, Spain", null, "", 0));
		assertThat(qualified.warnings()).noneSatisfy(w -> assertThat(w).contains("Multiple locations matched"));
	}

	@Test
	void requiresSafeSourceAndFallsBackToPlaceId() throws Exception {
		when(client.request(any())).thenReturn(mapper.readTree(
				"""
						{"local_results":[
						  {"title":"Own site","website":"https://attraction.example/path","rating":4.5,"reviews":120},
						  {"title":"A & B","website":"javascript:alert(1)","place_id":"ChIJ_123","rating":4.5,"reviews":120},
						  {"title":"Api link","website":"https://serpapi.com/search.json?api_key=secret","rating":4.5,"reviews":120},
						  {"title":"Credential link","website":"https://example.org/?api_key=secret","rating":4.5,"reviews":120},
						  {"title":"Encoded credential","website":"https://example.org/?other=1&%61pi_key=secret","rating":4.5,"reviews":120},
						  {"title":"Bad ID","place_id":"bad&id","rating":4.5,"reviews":120},
						  {"title":"User info","website":"https://user:pass@example.org","rating":4.5,"reviews":120}
						]}
						"""));
		var result = provider.search(destination);
		assertThat(result.items()).extracting(VacationPlanModels.AttractionOption::sourceUrl).containsExactly(
				"https://attraction.example/path",
				"https://www.google.com/maps/search/?api=1&query=A+%26+B&query_place_id=ChIJ_123");
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Excluded 5", "source"));
	}

	@Test
	void distinguishesLegitimateEmptyResponseFromMalformedAndFailedResponses() throws Exception {
		when(client.request(any()))
				.thenReturn(mapper.readTree("{\"search_metadata\":{\"status\":\"Success\"}}"), mapper.readTree("{}"),
						mapper.readTree("{\"local_results\":null}"),
						mapper.readTree("{\"search_metadata\":{\"status\":\"Error\"},\"local_results\":[]}"))
				.thenThrow(new TravelSearchException("failure with secret"));
		var empty = provider.search(destination);
		assertThat(empty.items()).isEmpty();
		assertThat(empty.warnings()).anySatisfy(w -> assertThat(w).contains("No usable"));
		for (int i = 0; i < 4; i++) {
			var failed = provider.search(destination);
			assertThat(failed.items()).isEmpty();
			assertThat(failed.warnings()).anySatisfy(w -> assertThat(w).contains("failed or returned an invalid"));
			assertThat(failed.warnings()).noneSatisfy(w -> assertThat(w).contains("secret"));
		}
	}

	@Test
	void validatesIndependentRadiusPropertyAndBinding() {
		assertThat(properties.getAttractionSearchRadiusKm()).isEqualTo(30);
		for (double invalid : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
			assertThatThrownBy(() -> properties.setAttractionSearchRadiusKm(invalid))
					.isInstanceOf(IllegalArgumentException.class);
		}
		var source = new MapConfigurationPropertySource(Map.of("embabel.vacation.attraction-search-radius-km", "12"));
		var bound = new Binder(source).bind("embabel.vacation", VacationPlannerProperties.class).get();
		assertThat(bound.getAttractionSearchRadiusKm()).isEqualTo(12);
		assertThat(bound.getStaySearchRadiusKm()).isEqualTo(30);
		var invalid = new MapConfigurationPropertySource(Map.of("embabel.vacation.attraction-search-radius-km", "0"));
		assertThatThrownBy(() -> new Binder(invalid).bind("embabel.vacation", VacationPlannerProperties.class))
				.isInstanceOf(BindException.class);
	}
}

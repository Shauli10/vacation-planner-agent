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
import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ReviewQualityFilteringTest {
	private final ObjectMapper json = new ObjectMapper();
	private final SerpApiSearchClient client = mock(SerpApiSearchClient.class);
	private final VacationPlannerProperties properties = new VacationPlannerProperties();
	private final VacationPlanModels.DestinationOption destination = new VacationPlanModels.DestinationOption("Paris",
			"France", "", 0);

	@Test
	void hotelAndRentalThresholdsAreInclusiveAndAppliedBeforeLimit() throws Exception {
		when(client.locations(any())).thenReturn(json.readTree("[]"));
		when(client.request(any())).thenAnswer(invocation -> {
			Map<String, String> parameters = invocation.getArgument(0);
			return json.readTree(parameters.containsKey("vacation_rentals") ? """
					{"properties":[
					{"name":"Rental fail","link":"https://example.org/a","overall_rating":3.99,"reviews":100},
					{"name":"Rental pass","link":"https://example.org/b","overall_rating":4.0,"reviews":100}]}
					""" : """
					{"properties":[
					{"name":"Few","link":"https://example.org/1","overall_rating":4.9,"reviews":99},
					{"name":"Missing reviews","link":"https://example.org/2","overall_rating":5},
					{"name":"Missing rating","link":"https://example.org/3","reviews":100},
					{"name":"Bad rating","link":"https://example.org/4","overall_rating":5.1,"reviews":100},
					{"name":"Noninteger reviews","link":"https://example.org/5","overall_rating":4.5,"reviews":100.5},
					{"name":"Hotel pass","link":"https://example.org/6","overall_rating":4.0,"reviews":100}]}
					""");
		});
		var date = LocalDate.now().plusDays(10);
		var request = new VacationPlanModels.TripRequest(null, "Paris", date, date.plusDays(2), 1, "solo", 0, 0, "USD",
				List.of(), List.of(), 1, 0, List.of(), false, true, false);
		var result = new SerpApiHotelsProvider(client, properties).searchHotels(request, destination, 1);
		assertThat(result.items()).extracting(VacationPlanModels.HotelOption::name).containsExactly("Hotel pass",
				"Rental pass");
		assertThat(result.items()).allSatisfy(item -> assertThat(item.reviews()).isEqualTo(100));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Excluded 5 hotel", "100 reviews"));
		assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("Excluded 1 vacation rental", "4.0/5"));
	}

	@Test
	void mapsAttractionsAndRestaurantsExcludeLowMissingAndInvalidReviewData() throws Exception {
		when(client.locations(any())).thenReturn(json.readTree("[]"));
		when(client.request(any())).thenReturn(json.readTree("""
				{"local_results":[
				{"title":"Boundary","website":"https://example.org/1","rating":4.0,"reviews":100},
				{"title":"Low rating","website":"https://example.org/2","rating":3.99,"reviews":100},
				{"title":"Few reviews","website":"https://example.org/3","rating":5,"reviews":99},
				{"title":"Missing rating","website":"https://example.org/4","reviews":500},
				{"title":"Missing reviews","website":"https://example.org/5","rating":4.5},
				{"title":"Invalid rating","website":"https://example.org/6","rating":6,"reviews":100},
				{"title":"Invalid count","website":"https://example.org/7","rating":4.5,"reviews":"100"}]}
				"""));
		var attractions = new SerpApiMapsAttractions(client, properties).search(destination);
		var restaurants = new SerpApiMapsRestaurants(client, properties).search(destination);
		assertThat(attractions.items()).extracting(VacationPlanModels.AttractionOption::name)
				.containsExactly("Boundary");
		assertThat(restaurants.items()).extracting(VacationPlanModels.RestaurantOption::name)
				.containsExactly("Boundary");
		assertThat(attractions.warnings())
				.anySatisfy(w -> assertThat(w).contains("Excluded 6 attraction", "100 reviews"));
		assertThat(restaurants.warnings())
				.anySatisfy(w -> assertThat(w).contains("Excluded 6 restaurant", "100 reviews"));
	}
}

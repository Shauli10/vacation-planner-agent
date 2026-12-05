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

import java.time.LocalDate;
import java.util.List;

import com.embabel.agent.domain.io.UserInput;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.VacationProviders;
import com.shauli.vacationplanner.provider.search.WebTravelResearch;
import com.shauli.vacationplanner.support.BudgetCalculator;
import com.shauli.vacationplanner.support.ItineraryBuilder;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ReviewQualityPlanTest {
	@Test
	void filtersAllProviderResultsBeforeDailyPlanAndBudget() {
		var properties = new VacationPlannerProperties();
		properties.getProviders().setMode("hybrid");
		var research = mock(WebTravelResearch.class);
		var hotels = mock(VacationProviders.HotelsProvider.class);
		var validAttraction = new VacationPlanModels.AttractionOption("Museum", "Museum", 0, 0, "https://example.org",
				4.0, 100, null, null);
		var invalidAttraction = new VacationPlanModels.AttractionOption("Poor", "Museum", 0, 0, "https://example.org",
				3.9, 500, null, null);
		var validRestaurant = new VacationPlanModels.RestaurantOption("Cafe", "Restaurant", null, "https://example.org",
				4.0, 100);
		var invalidRestaurant = new VacationPlanModels.RestaurantOption("Few", "Restaurant", null,
				"https://example.org", 4.9, 99);
		var validHotel = new VacationPlanModels.HotelOption("Hotel", 100, "USD", 4.0, "City", null, "hotel", null,
				"https://example.org", null, false, null, 100);
		var invalidHotel = new VacationPlanModels.HotelOption("No reviews", 100, "USD", 4.5, "City", null, "hotel",
				null, "https://example.org", null, false, null, null);
		when(hotels.searchHotels(any(), any(), anyInt()))
				.thenReturn(new VacationPlanModels.HotelOptions(List.of(invalidHotel, validHotel)));
		when(research.mapAttractions(any()))
				.thenReturn(new VacationPlanModels.AttractionOptions(List.of(invalidAttraction, validAttraction)));
		when(research.restaurants(any())).thenReturn(
				new VacationPlanModels.RestaurantOptions(List.of(invalidRestaurant, validRestaurant), List.of()));
		var planner = new VacationPlannerAgent(properties, mock(VacationProviders.DestinationInsightProvider.class),
				mock(VacationProviders.FlightsProvider.class), hotels,
				mock(VacationProviders.AttractionsProvider.class), new ItineraryBuilder(properties),
				new BudgetCalculator(properties), research);
		var start = LocalDate.now().plusDays(10);
		var request = new VacationPlanModels.TripRequest(null, "Paris", start, start.plusDays(1), 1, "solo", 0, 0,
				"USD", List.of(), List.of(), 1, 0, List.of(), false, true, true);
		var plan = planner.planTrip(new UserInput("Paris"), planner.validateTripRequest(request), null);
		assertThat(plan.hotels()).containsExactly(validHotel);
		assertThat(plan.attractions()).containsExactly(validAttraction);
		assertThat(plan.dailyPlans().getFirst().activities()).containsExactly(validAttraction);
		assertThat(plan.dailyPlans().getFirst().lunch()).isEqualTo(validRestaurant);
		assertThat(plan.dailyPlans().getFirst().dinner()).isNull();
		assertThat(plan.warnings()).anyMatch(w -> w.contains("Excluded 1 stay"));
		assertThat(plan.warnings()).anyMatch(w -> w.contains("Excluded 1 attraction"));
		assertThat(plan.warnings()).anyMatch(w -> w.contains("Excluded 1 restaurant"));
	}
}

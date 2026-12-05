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

import java.time.LocalDate;
import java.util.List;

import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ItineraryRestaurantsTest {
	@Test
	void assignsDistinctPlacesAndShowsGapsAcrossAllDates() {
		var properties = new VacationPlannerProperties();
		properties.setMaxAttractionsPerDay(1);
		var start = LocalDate.of(2027, 3, 10);
		var request = new VacationPlanModels.TripRequest(null, "Paris", start, start.plusDays(2), 1, "solo", 0, 0,
				"USD", List.of(), List.of());
		var attractions = new VacationPlanModels.AttractionOptions(
				List.of(new VacationPlanModels.AttractionOption("Museum", "Museum", 0, 0, "https://example.org")));
		var restaurants = new VacationPlanModels.RestaurantOptions(
				List.of(restaurant("First"), restaurant("Second"), restaurant("Third")), List.of("Restaurant warning"));
		var result = new ItineraryBuilder(properties).build(request, attractions, restaurants);
		assertThat(result.days()).hasSize(3);
		assertThat(result.days().get(0).lunch().name()).isEqualTo("First");
		assertThat(result.days().get(0).dinner().name()).isEqualTo("Second");
		assertThat(result.days().get(1).lunch().name()).isEqualTo("Third");
		assertThat(result.days().get(1).dinner()).isNull();
		assertThat(result.days().get(2).lunch()).isNull();
		assertThat(result.days().get(0).activities()).hasSize(1);
		assertThat(result.days().get(1).activities()).isEmpty();
		assertThat(result.days().get(2).date()).isEqualTo(start.plusDays(2));
		assertThat(result.warnings()).contains("Restaurant warning");
		assertThat(result.warnings()).anyMatch(w -> w.contains("missing meals"));
	}

	private static VacationPlanModels.RestaurantOption restaurant(String name) {
		return new VacationPlanModels.RestaurantOption(name, "Restaurant", null, "https://example.org", null, null);
	}
}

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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import org.springframework.stereotype.Component;

@Component
public class ItineraryBuilder {

	private final VacationPlannerProperties properties;

	public ItineraryBuilder(VacationPlannerProperties properties) {
		this.properties = properties;
	}

	public VacationPlanModels.DailyItinerary build(VacationPlanModels.TripRequest request,
			VacationPlanModels.AttractionOptions attractions) {
		return build(request, attractions, new VacationPlanModels.RestaurantOptions(List.of(), List.of()));
	}

	public VacationPlanModels.DailyItinerary build(VacationPlanModels.TripRequest request,
			VacationPlanModels.AttractionOptions attractions, VacationPlanModels.RestaurantOptions restaurants) {
		int days = estimateDays(request.startDate(), request.endDate());
		var results = new ArrayList<VacationPlanModels.DailyPlan>();

		int perDay = Math.max(1, properties.getMaxAttractionsPerDay());
		List<VacationPlanModels.AttractionOption> all = attractions.items();

		for (int day = 0; day < days; day++) {
			var picks = new ArrayList<VacationPlanModels.AttractionOption>();
			for (int i = 0; i < perDay; i++) {
				int index = day * perDay + i;
				if (index >= all.size()) {
					break;
				}
				picks.add(all.get(index));
			}

			LocalDate date = request.startDate() == null
					? LocalDate.now().plusDays(day)
					: request.startDate().plusDays(day);

			int lunchIndex = day * 2;
			var lunch = lunchIndex < restaurants.items().size() ? restaurants.items().get(lunchIndex) : null;
			var dinner = lunchIndex + 1 < restaurants.items().size() ? restaurants.items().get(lunchIndex + 1) : null;
			results.add(new VacationPlanModels.DailyPlan(date, picks,
					"Suggestions only; order, travel time and availability have not been verified.", lunch, dinner));
		}

		var warnings = new ArrayList<>(attractions.warnings());
		warnings.addAll(restaurants.warnings());
		if (restaurants.items().size() < days * 2) {
			warnings.add(
					"Not enough distinct restaurants were found for every lunch and dinner; missing meals are unassigned.");
		}
		if (all.size() > days * perDay) {
			warnings.add("Some attractions remain unassigned to a day; see the full attraction list.");
		}
		return new VacationPlanModels.DailyItinerary(results, warnings);
	}

	private static int estimateDays(LocalDate start, LocalDate end) {
		if (start == null || end == null) {
			return 3;
		}
		long days = ChronoUnit.DAYS.between(start, end) + 1;
		return (int) Math.max(1, days);
	}
}

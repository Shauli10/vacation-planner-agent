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

import com.shauli.vacationplanner.model.VacationPlanModels.TripRequest;

import java.util.List;

record TravelGuests(int adults, int children, List<Integer> ages) {
	static TravelGuests from(TripRequest request, boolean requireAges) {
		Integer adults = request.adults();
		Integer children = request.children();
		if (adults != null && adults == request.travelers() && children == null) {
			children = 0;
		}
		if (adults == null || children == null || adults < 1 || children < 0
				|| adults + children != request.travelers()) {
			throw new TravelSearchException(
					"Specify the number of adults and children; their sum must match travelers.");
		}
		var ages = request.childrenAges() == null ? List.<Integer>of() : request.childrenAges();
		if (ages.stream().anyMatch(age -> age == null || age < 0 || age > 17) || ages.size() > children
				|| (requireAges && ages.size() != children)) {
			throw new TravelSearchException("Specify a valid age (0-17) for each child.");
		}
		return new TravelGuests(adults, children, ages);
	}
}
